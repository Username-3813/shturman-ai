package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import ru.shturmanai.integration.catalog.*;
import ru.shturmanai.service.BudgetMath;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DailyPlanningTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final LocalDate DATE=LocalDate.of(2027,5,10);
    private final ServerRulesRouteBuilder planner=new ServerRulesRouteBuilder();

    private static BigDecimal money(String n) {return new BigDecimal(n);}
    private static DailyPlanningSettings.Meal meal(DailyPlanningSettings.MealMode mode,String start,String end,int duration,String price,String preferences) {
        return new DailyPlanningSettings.Meal(DailyPlanningSettings.MealKind.LUNCH,mode,LocalTime.parse(start),
                LocalTime.parse(end),duration,price==null?null:money(price),preferences);
    }
    private static DailyPlanningSettings settings(DailyPlanningSettings.Meal meal) {
        return new DailyPlanningSettings(List.of(),List.of(meal));
    }
    private static RouteGenerationRequest request(DailyPlanningSettings s,List<String> required) {
        return new RouteGenerationRequest(1L,"Казань",money("55.79"),money("49.10"),"Europe/Moscow",DATE,DATE,
                money("10000"),1+s.children().size(),1,s.children().size(),"RUB",List.of("музей"),
                new RoutePreferences(Pace.MODERATE,!s.children().isEmpty(),10,"WALK",PacePolicy.MODERATE),false,null,
                new PlanningConstraints(null,null,required,false,TripLogistics.EMPTY,s));
    }
    private static CatalogPlace place(String id,String rubric,boolean known) {
        return new CatalogPlace(id,rubric,"Адрес",money("55.790000"),money("49.100000"),null,null,List.of(rubric),
                List.of(),"branch",known?CatalogOpeningHours.parse(JSON.readTree("{\"is_24x7\":true}"),JSON.readTree("[]")):null);
    }
    private static Trip trip(DailyPlanningSettings s) {
        var trip=new Trip();trip.setStartDate(DATE);trip.setEndDate(DATE);trip.setAdultsCount(2);
        trip.setChildrenCount(s.children().size());trip.normalizeGroup();trip.setDailyPlanning(s.toJson());
        return trip;
    }
    private static RoutePoint point(PointType type) {
        var p=new RoutePoint();p.setId(8L);p.setDayPlanId(2L);p.setOrderIndex(1);p.setType(type);p.setName("Точка");
        return p;
    }
    private static void amount(String expected,BigDecimal actual) {assertEquals(0,money(expected).compareTo(actual));}

    @Test
    void ageAndMealValidationRejectsInvalidOrDuplicateInput() {
        assertThrows(IllegalArgumentException.class,()->new DailyPlanningSettings.Child(18));
        assertThrows(IllegalArgumentException.class,()->settings(meal(DailyPlanningSettings.MealMode.BREAK,"12:00","12:20",60,"500",null)));
        var m=meal(DailyPlanningSettings.MealMode.BREAK,"12:00","15:00",60,"500",null);
        assertThrows(IllegalArgumentException.class,()->new DailyPlanningSettings(List.of(),List.of(m,m)));
        assertThrows(IllegalArgumentException.class,()->settings(m).validateChildren(1));
    }

    @Test
    void mostRestrictiveFamilyProfileAndUnknownAge() {
        var rules=FamilyRules.DEFAULT;
        assertEquals(rules.under7(),rules.forChildren(List.of(new DailyPlanningSettings.Child(15),new DailyPlanningSettings.Child(4))));
        assertEquals(rules.under7(),rules.forChildren(List.of(new DailyPlanningSettings.Child(null))));
        assertEquals(rules.age7To12(),rules.forChildren(List.of(new DailyPlanningSettings.Child(9))));
        assertThrows(IllegalArgumentException.class,()->new FamilyRules(rules.age13To17(),rules.age7To12(),rules.under7()));
    }

    @Test
    void mealFindsGapWithoutOverlappingTravelOrVisit() {
        var s=settings(meal(DailyPlanningSettings.MealMode.BREAK,"12:00","15:00",60,"500",null));
        var result=DailyAgenda.evaluate(s,null,540,1260,List.of(
                new DailyAgenda.Slot(1,"ATTRACTION",690,750,"WALK",10),
                new DailyAgenda.Slot(2,"ATTRACTION",840,900,"WALK",15)),null,0);
        assertTrue(result.feasible());assertEquals(1,result.mealCount());
        assertEquals(LocalTime.of(12,30),result.blocks().getFirst().start());
        assertEquals(LocalTime.of(13,30),result.blocks().getFirst().end());
    }

    @Test
    void unplannedAndSkippedMealsAreDifferent() {
        var s=settings(meal(DailyPlanningSettings.MealMode.BREAK,"12:00","13:00",60,null,null));
        var occupied=List.of(new DailyAgenda.Slot(1,"ATTRACTION",720,780,null,0));
        var r=DailyAgenda.evaluate(s,null,540,1260,occupied,null,0);
        assertEquals(0,r.mealCount());assertTrue(r.warnings().contains("MEAL_NOT_PLANNED: LUNCH"));
        var skip=DailyAgenda.evaluate(settings(meal(DailyPlanningSettings.MealMode.SKIP,"12:00","13:00",60,null,null)),null,540,1260,occupied,null,0);
        assertTrue(skip.warnings().isEmpty());
    }

    @Test
    void familyRestAfterWalkingAndTravelLimits() {
        var s=new DailyPlanningSettings(List.of(new DailyPlanningSettings.Child(5)),List.of());
        var family=FamilyRules.DEFAULT.under7();
        var r=DailyAgenda.evaluate(s,family,540,900,
                List.of(new DailyAgenda.Slot(1,"WALK",600,645,"WALK",20)),"WALK",10);
        assertTrue(r.feasible());assertEquals(3,r.blocks().size());
        assertEquals(LocalTime.of(9,45),r.blocks().getFirst().start());
        assertFalse(DailyAgenda.evaluate(s,family,540,900,List.of(new DailyAgenda.Slot(1,"WALK",600,646,"WALK",20)),null,0).feasible());
        assertFalse(DailyAgenda.evaluate(s,family,540,900,List.of(new DailyAgenda.Slot(1,"ATTRACTION",600,645,"WALK",46)),null,0).feasible());
    }

    @Test
    void defaultsAndFamilyWalkDurationAreAppliedInActualRoute() {
        var defaults=DailyPlanningSettings.defaults(2);
        assertEquals(2,defaults.children().size());
        assertNull(defaults.children().getFirst().age());
        assertEquals(LocalTime.of(8,0),defaults.meals().getFirst().windowStart());
        assertEquals(30,defaults.meals().getFirst().durationMinutes());
        var settings=new DailyPlanningSettings(List.of(new DailyPlanningSettings.Child(5)),List.of());
        var r=request(settings,List.of("park"));
        var p=place("park","Парк",true);
        var route=new AiRouteValidator(JSON,25).validateCatalog(planner.build(r,List.of(p)),r,CatalogCandidates.index(List.of(p)));
        assertEquals(45,route.days().getFirst().points().getFirst().durationMinutes());
        assertEquals(4,ServerRulesRouteBuilder.policy(r).maxPointsPerDay());
    }

    @Test
    void partialReplacementPreservesMealIntervals() {
        var s=settings(meal(DailyPlanningSettings.MealMode.BREAK,"12:00","15:00",60,"500",null));
        var r=request(s,List.of());
        var old=point(PointType.ATTRACTION);
        old.setDgisId("old");old.setCatalogVerifiedAt(DATE.minusDays(1).atStartOfDay());old.setSource(PointSource.AI);
        old.setLatitude(money("55.79"));old.setLongitude(money("49.10"));
        old.setStartTime(LocalTime.of(10,0));old.setEndTime(LocalTime.of(11,30));old.setOpeningHoursChecked(true);
        var partial=new PartialRoutePlanner();
        var museum=place("new-museum","Музей",true);
        assertEquals("new-museum",partial.planDay(r,DATE,List.of(old),List.of(museum),new HashSet<>(),
                DATE.minusDays(1).atStartOfDay()).getFirst().replacement().externalId());
        var restaurant=place("new-cafe","Кафе",true);
        assertNull(partial.planDay(r,DATE,List.of(old),List.of(restaurant),new HashSet<>(),
                DATE.minusDays(1).atStartOfDay()).getFirst().replacement());
    }

    @Test
    void verifiedVenueReplacesBreakButUnverifiedFallsBack() {
        var s=settings(meal(DailyPlanningSettings.MealMode.VENUE,"12:00","15:00",60,"500",null));
        var good=DailyAgenda.evaluate(s,null,540,1260,List.of(new DailyAgenda.Slot(1,"FOOD",720,780,null,0,true)),null,0);
        assertEquals(DailyAgenda.Kind.MEAL_VENUE,good.blocks().getFirst().kind());
        var bad=DailyAgenda.evaluate(s,null,540,1260,List.of(new DailyAgenda.Slot(1,"FOOD",720,780,null,0,false)),null,0);
        assertEquals(DailyAgenda.Kind.MEAL_BREAK,bad.blocks().getFirst().kind());
        assertTrue(bad.warnings().stream().anyMatch(w->w.startsWith("MEAL_VENUE_UNAVAILABLE")));
    }

    @Test
    void plannerReservesMealAndUsesOnlyConfirmedFood() {
        var s=settings(meal(DailyPlanningSettings.MealMode.VENUE,"12:00","15:00",60,"500",null));
        var r=request(s,List.of("museum"));
        var places=List.of(place("museum","Музей",true),place("cafe","Кафе",true));
        var raw=planner.build(r,places);
        var validated=new AiRouteValidator(JSON,25).validateCatalog(raw,r,CatalogCandidates.index(places));
        assertTrue(validated.days().getFirst().points().stream().anyMatch(p->"cafe".equals(p.dgisId())));
        assertFalse(raw.contains("MEAL_VENUE_UNAVAILABLE"));
        var uncertain=List.of(place("museum","Музей",true),place("cafe","Кафе",false));
        var fallback=planner.build(r,uncertain);
        assertTrue(fallback.contains("MEAL_VENUE_UNAVAILABLE"));
        assertFalse(fallback.contains("\"dgisId\":\"cafe\""));
    }

    @Test
    void mandatoryVisitMayDisplaceMealAndOptionalVisitDoesNot() {
        var s=settings(meal(DailyPlanningSettings.MealMode.BREAK,"09:00","10:00",60,null,null));
        var p=place("museum","Музей",true);
        var optional=request(s,List.of());
        var a=new AiRouteValidator(JSON,25).validateCatalog(planner.build(optional,List.of(p)),optional,CatalogCandidates.index(List.of(p)));
        assertEquals(LocalTime.of(10,0),a.days().getFirst().points().getFirst().start());
        var required=request(s,List.of("museum"));
        assertTrue(planner.build(required,List.of(p)).contains("MEAL_NOT_PLANNED"));
    }

    @Test
    void snapshotKeepsProfileAndDoesNotSendPrivatePreferencesOrAgesToAi() {
        var settings=new DailyPlanningSettings(List.of(new DailyPlanningSettings.Child(5)),
                List.of(meal(DailyPlanningSettings.MealMode.VENUE,"12:00","15:00",60,"700","PRIVATE-FOOD-PREFERENCE")));
        var r=request(settings,List.of());
        var stored=JSON.readValue(JSON.writeValueAsString(r),RouteGenerationRequest.class);
        assertEquals(settings,stored.constraints().dailyPlanning());
        assertEquals(r.plannerProfile(),stored.plannerProfile());
        var prompt=new RoutePromptBuilder().userPrompt(r,List.of(place("m","Музей",true)));
        assertFalse(prompt.contains("PRIVATE-FOOD-PREFERENCE"));assertFalse(prompt.contains("\"age\""));
        var t=trip(settings);assertFalse(JSON.writeValueAsString(t).contains("PRIVATE-FOOD-PREFERENCE"));
    }

    @Test
    void ageTiersSumPerChildAndUnknownAgeRemainsUnknown() {
        var s=new DailyPlanningSettings(List.of(new DailyPlanningSettings.Child(3),new DailyPlanningSettings.Child(10),new DailyPlanningSettings.Child(null)),List.of());
        var t=trip(s);var p=point(PointType.ATTRACTION);p.setCostEstimate(money("500"));
        p.setCostSource(CostSource.MANUAL);
        p.setVisitPrice(new PriceTerms(PriceTerms.Quality.CONFIRMED,PriceTerms.Unit.PER_PERSON,null,"Прайс",DATE,
                List.of(new AgeRate(0,6,money("0")),new AgeRate(7,17,money("200")))));
        var b=BudgetMath.calculate(t,List.of(p),List.of(),Map.of());
        amount("1200",b.confirmedPlanned());assertEquals(1,b.unknownParts());assertFalse(b.forecastComplete());
        assertThrows(IllegalArgumentException.class,()->AgeRate.checked(List.of(new AgeRate(0,7,money("0")),new AgeRate(7,17,money("100")))));
    }

    @Test
    void mealBreakAndVenueAverageDoNotDoubleCountConfirmedPrice() {
        var s=settings(meal(DailyPlanningSettings.MealMode.VENUE,"12:00","15:00",60,"500",null));
        var t=trip(s);var p=point(PointType.FOOD);
        var block=new DailyAgenda.Block(DailyAgenda.Kind.MEAL_VENUE,DailyPlanningSettings.MealKind.LUNCH,
                LocalTime.of(12,0),LocalTime.of(13,0),money("500"),1);
        t.setDailyAgenda(DailyAgenda.write(List.of(new DailyAgenda.Day(2L,DATE,1,new DailyAgenda.Schedule(true,List.of(block),List.of())))));
        var estimate=BudgetMath.calculate(t,List.of(p),List.of(),Map.of());
        assertEquals(1,estimate.articles().size());amount("1000",estimate.approximatePlanned());
        p.setCostEstimate(money("800"));p.setVisitPrice(new PriceTerms(PriceTerms.Quality.CONFIRMED,PriceTerms.Unit.PER_GROUP,null,"Прайс",DATE));
        var confirmed=BudgetMath.calculate(t,List.of(p),List.of(),Map.of());
        assertEquals(1,confirmed.articles().size());amount("800",confirmed.confirmedPlanned());amount("0",confirmed.approximatePlanned());
        var b=new DailyAgenda.Block(DailyAgenda.Kind.MEAL_BREAK,block.meal(),block.start(),block.end(),money("300"),null);
        t.setDailyAgenda(DailyAgenda.write(List.of(new DailyAgenda.Day(2L,DATE,1,new DailyAgenda.Schedule(true,List.of(b),List.of())))));
        var br=BudgetMath.calculate(t,List.of(),List.of(),Map.of());
        assertEquals(1,br.articles().size());amount("600",br.approximatePlanned());assertNull(br.articles().getFirst().pointId());
    }
}
