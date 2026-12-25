package ru.shturmanai.service.demo;

import org.junit.jupiter.api.Test;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.shturmanai.service.demo.DemoModels.*;

class DemoServiceTest {
    private final DemoService demo=new DemoService();

    private Command command(State state,Action action,String point,Integer day,Integer budget) {
        return new Command(state,action,point,day,budget);
    }
    private View point(View view,Action action,String id) {
        return demo.act(command(view.state(),action,id,null,null));
    }
    private View rain(View view,Action action,int day) {
        return demo.act(command(view.state(),action,null,day,null));
    }
    private static Point find(View view,String id) {
        return view.days().stream().flatMap(d->d.points().stream()).filter(p->p.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void fivePreparedTemplatesMatchAgreedDurationsAndGroups() {
        var catalog=demo.catalog(true);
        assertTrue(catalog.demo());assertTrue(catalog.enabled());assertEquals("SCHEMATIC",catalog.mapMode());
        assertEquals(List.of("spb","moscow","kazan","sochi","samara"),catalog.templates().stream().map(Card::id).toList());
        assertEquals(List.of(5,3,3,7,2),catalog.templates().stream().map(Card::durationDays).toList());
        assertEquals(1,catalog.templates().getFirst().children());
        var ids=new HashSet<String>();
        for(var card:catalog.templates()) {
            var view=demo.open(card.id());assertEquals(card.durationDays(),view.days().size());
            assertTrue(view.demo());assertEquals("DEMO_ESTIMATE",view.budget().priceQuality());
            for(var day:view.days()) {
                assertEquals(3,day.points().size());
                for(var p:day.points()) {
                    assertTrue(ids.add(p.id()));assertTrue(p.id().startsWith("demo-"+card.id()+"-"));
                    assertTrue(p.id().matches(POINT_ID));assertTrue(p.mapX()>=0 && p.mapX()<=100 && p.mapY()>=0 && p.mapY()<=100);
                    assertTrue(p.startTime().compareTo(p.endTime())<0);
                }
            }
        }
        assertEquals(60,ids.size());
    }

    @Test
    void disabledCatalogHasNoTemplatesAndUnknownTemplateDoesNotCreateTrip() {
        assertFalse(demo.catalog(false).enabled());assertTrue(demo.catalog(false).templates().isEmpty());
        assertThrows(NotFoundException.class,()->demo.open("unknown"));
    }

    @Test
    void budgetCalculatesGroupAmountsAndDoesNotMutateInitialTemplate() {
        var before=demo.open("samara");
        var budget=before.budget();
        assertEquals("RUB",budget.currency());
        assertEquals(budget.visitRub()+budget.foodRub()+budget.transportRub(),budget.plannedRub());
        int sum=before.days().stream().flatMap(d->d.points().stream()).mapToInt(p->p.costRub()+p.transferCostRub()).sum();
        assertEquals(sum,budget.plannedRub());
        var after=demo.act(command(before.state(),Action.SET_BUDGET,null,null,0));
        assertEquals(0,after.state().budgetRub());assertTrue(after.budget().overBudget());
        assertEquals(-sum,after.budget().remainingRub());
        assertEquals(before.state(),demo.open("samara").state());
        assertThrows(BadRequestException.class,()->demo.act(command(before.state(),Action.SET_BUDGET,null,null,-1)));
    }

    @Test
    void replacingAPlaceKeepsScheduleAndUpdatesGroupEstimate() {
        var before=demo.open("spb");var original=before.days().getFirst().points().getFirst();String id=original.id();
        var after=point(before,Action.REPLACE_POINT,id);var replacement=find(after,id);
        assertEquals(original.alternativeName(),replacement.name());
        assertTrue(replacement.replaced());assertEquals(original.startTime(),replacement.startTime());assertEquals(original.endTime(),replacement.endTime());
        assertEquals(before.budget().plannedRub()-original.costRub()+replacement.costRub(),after.budget().plannedRub());
        assertEquals(before.state(),point(after,Action.REPLACE_POINT,id).state());
        assertEquals(before.state(),demo.open("spb").state());
    }

    @Test
    void removalRestorationAndResetAreIsolatedAndKeepOriginalTimes() {
        var before=demo.open("kazan");String id=before.days().getFirst().points().get(1).id();
        var replaced=point(before,Action.REPLACE_POINT,id);
        var removed=point(replaced,Action.REMOVE_POINT,id);var p=find(removed,id);
        assertTrue(p.removed());assertEquals(replaced.budget().plannedRub()-p.costRub()-p.transferCostRub(),removed.budget().plannedRub());
        assertEquals(removed.state(),point(removed,Action.REMOVE_POINT,id).state());
        assertEquals(replaced.state(),point(removed,Action.RESTORE_POINT,id).state());
        var reset=demo.act(command(removed.state(),Action.RESET,null,null,null));
        assertEquals(before.state(),reset.state());assertEquals(before.days(),reset.days());
    }

    @Test
    void pinnedAndVisitedPlacesAreProtectedAgainstManualChanges() {
        var before=demo.open("moscow");
        String a=before.days().getFirst().points().getFirst().id(),b=before.days().getFirst().points().getLast().id();
        var marked=point(point(before,Action.PIN_POINT,a),Action.MARK_VISITED,b);
        assertThrows(ConflictException.class,()->point(marked,Action.REPLACE_POINT,a));
        assertThrows(ConflictException.class,()->point(marked,Action.REMOVE_POINT,b));
        assertEquals(List.of(a),marked.state().pinned());assertEquals(List.of(b),marked.state().visited());
        assertTrue(find(point(point(marked,Action.UNPIN_POINT,a),Action.REMOVE_POINT,a),a).removed());
        var removed=point(before,Action.REMOVE_POINT,a);
        assertThrows(ConflictException.class,()->point(removed,Action.PIN_POINT,a));
        assertThrows(ConflictException.class,()->point(removed,Action.MARK_VISITED,a));
    }

    @Test
    void rainPreviewAndExplicitApplyAffectOnlyOpenUnprotectedPlacesOnSelectedDay() {
        var before=demo.open("moscow");
        String protectedId=before.days().getFirst().points().getFirst().id();
        String otherId=before.days().getFirst().points().getLast().id();
        var marked=point(before,Action.MARK_VISITED,protectedId);
        var preview=rain(marked,Action.RAIN_PREVIEW,1);
        assertEquals(marked.state(),preview.state());assertEquals(marked.days(),preview.days());
        assertEquals(List.of(protectedId),preview.rainPreview().protectedPointIds());
        assertEquals(List.of(otherId),preview.rainPreview().changes().stream().map(Change::pointId).toList());
        assertEquals(Action.RAIN_APPLY,preview.suggestions().getFirst().action());
        var applied=rain(marked,Action.RAIN_APPLY,1);
        assertEquals(Integer.valueOf(1),applied.state().rainDay());
        assertFalse(find(applied,protectedId).replaced());assertTrue(find(applied,protectedId).visited());
        assertTrue(find(applied,otherId).indoor());assertTrue(find(applied,otherId).replaced());
        assertEquals(marked.days().get(1),applied.days().get(1));
        assertEquals(preview.rainPreview().afterPlannedRub(),applied.budget().plannedRub());
        assertEquals(applied.state(),rain(applied,Action.RAIN_APPLY,1).state());
    }

    @Test
    void rainRespectsRemovedPointsAndValidDay() {
        var before=demo.open("samara");String id=before.days().getFirst().points().getFirst().id();
        var removed=point(before,Action.REMOVE_POINT,id);var preview=rain(removed,Action.RAIN_PREVIEW,1);
        assertFalse(preview.rainPreview().changes().stream().anyMatch(c->c.pointId().equals(id)));
        assertThrows(BadRequestException.class,()->rain(before,Action.RAIN_PREVIEW,3));
    }

    @Test
    void clientStateCannotInjectForeignUnknownDuplicateOrContradictoryIds() {
        var state=demo.open("kazan").state();
        String valid="demo-kazan-d1-p1";
        for(var ids:List.of(List.of("demo-moscow-d1-p1"),List.of("123"),List.of(valid,valid))) {
            var forged=new State(state.templateId(),state.budgetRub(),ids,List.of(),List.of(),List.of(),null);
            assertThrows(BadRequestException.class,()->demo.act(command(forged,Action.RESET,null,null,null)));
        }
        var invalid=new State("kazan",100,List.of(),List.of(valid),List.of(valid),List.of(),null);
        assertThrows(BadRequestException.class,()->demo.act(command(invalid,Action.RESET,null,null,null)));
        var missing=new State("kazan",100,null,List.of(),List.of(),List.of(),null);
        assertThrows(BadRequestException.class,()->demo.act(command(missing,Action.RESET,null,null,null)));
        assertThrows(BadRequestException.class,()->demo.act(command(state,Action.REPLACE_POINT,"demo-moscow-d1-p1",null,null)));
        assertThrows(BadRequestException.class,()->demo.act(command(state,Action.RESET,null,null,100)));
    }

    @Test
    void chatSelectsOnlyPreparedCitiesAndDoesNotEchoPrivateText() {
        var noCity=demo.chat(new Chat(null,"Построй поездку PRIVATE_PASSWORD в неизвестный город"));
        assertTrue(noCity.demo());assertNull(noCity.view());assertEquals(5,noCity.templates().size());
        assertFalse(noCity.message().contains("PRIVATE_PASSWORD"));
        var route=demo.chat(new Chat(null,"Создай маршрут по Санкт-Петербургу"));
        assertEquals("spb",route.view().template().id());assertEquals(5,route.view().days().size());
        var multiple=demo.chat(new Chat(null,"Москва или Казань"));
        assertNull(multiple.view());
        assertThrows(BadRequestException.class,()->demo.chat(new Chat(null,"a".repeat(301))));
    }

    @Test
    void chatBudgetAndReplacementProduceSuggestionsWithoutChangingState() {
        var view=demo.open("spb");
        var change=demo.chat(new Chat(view.state(),"Установи бюджет 10 000 рублей")).view();
        assertEquals(view.state(),change.state());var suggestion=change.suggestions().getFirst();
        assertEquals(Action.SET_BUDGET,suggestion.action());assertEquals(Integer.valueOf(10000),suggestion.budgetRub());
        assertTrue(demo.chat(new Chat(view.state(),"Бюджет -1000")).view().suggestions().isEmpty());
        assertTrue(demo.chat(new Chat(view.state(),"Бюджет 2000,50")).view().suggestions().isEmpty());
        var replace=demo.chat(new Chat(view.state(),"Замени Эрмитаж")).view();
        assertEquals(view.state(),replace.state());assertEquals(1,replace.suggestions().size());
        assertEquals("demo-spb-d1-p3",replace.suggestions().getFirst().pointId());
        var cheap=demo.chat(new Chat(view.state(),"Сделай дешевле")).view();
        assertEquals(view.state(),cheap.state());assertFalse(cheap.suggestions().isEmpty());
        for(var option:cheap.suggestions()) {
            var p=find(view,option.pointId());
            assertTrue(p.alternativeCostRub()<p.costRub());
        }
    }

    @Test
    void chatWeatherProducesPreviewAndUnsupportedCommandsDoNotLaunchAnything() {
        var view=demo.open("sochi");
        var forecast=demo.chat(new Chat(view.state(),"Дождь на день 2")).view();
        assertEquals(view.state(),forecast.state());assertEquals(2,forecast.rainPreview().dayNumber());
        assertEquals(Action.RAIN_APPLY,forecast.suggestions().getFirst().action());
        assertEquals(view.state(),demo.chat(new Chat(view.state(),"Купи билеты")).view().state());
        assertTrue(demo.chat(new Chat(view.state(),"Что взять")).message().contains("документы"));
    }
}
