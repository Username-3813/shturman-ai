package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.integration.catalog.CatalogPlace;
import tools.jackson.databind.json.JsonMapper;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class DailyCatalogSelectionTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final ServerRulesRouteBuilder rules=new ServerRulesRouteBuilder();
    private final RouteGenerationRequest r=CatalogGenerationTest.request(null,10);
    private CatalogPlace a=CatalogGenerationTest.place("a","Музей А","55.790000");
    private CatalogPlace b=CatalogGenerationTest.place("b","Музей Б","55.791000");

    private RouteGenerationRequest trip(int days) {
        return new RouteGenerationRequest(r.tripId(),r.city(),r.latitude(),r.longitude(),r.timezone(),
                r.startDate(),r.startDate().plusDays(days-1),r.budget(),r.peopleCount(),r.adultsCount(),r.childrenCount(),
                r.currency(),r.interests(),r.preferences(),false,null);
    }
    private CatalogPlace onlyOn(CatalogPlace p,LocalDate date) {
        var hours=new CatalogOpeningHours(Map.of(),Map.of(date,List.of(new CatalogOpeningHours.Interval(540,1260))),null,null);
        return new CatalogPlace(p.externalId(),p.name(),p.address(),p.latitude(),p.longitude(),p.rating(),
                p.reviewsCount(),p.rubrics(),p.photos(),p.type(),hours);
    }
    private String response(String date,String id,String comment) {
        return JSON.writeValueAsString(Map.of("days",List.of(Map.of("date",date,
                "points",List.of(Map.of("dgis_id",id,"comment",comment))))));
    }
    @Test void confirmedDateOverridesAreUsedBeforeModel() {
        var assigned=DailyCatalogSelection.allocate(r,List.of(onlyOn(a,r.endDate()),onlyOn(b,r.startDate())),rules,12,10);
        assertEquals(List.of("b"),assigned.getFirst().candidates().stream().map(CatalogPlace::externalId).toList());
        assertEquals(List.of("a"),assigned.getLast().candidates().stream().map(CatalogPlace::externalId).toList());
    }
    @Test void candidateLimitsAndCallGroupingForOneThreeSevenFourteenDays() {
        List<CatalogPlace> candidates=new ArrayList<>();
        for(int i=0;i<72;i++) candidates.add(CatalogGenerationTest.place("p"+i,"Музей "+i,"55.790000"));
        for(int n:List.of(1,3,7,14)) {
            var days=DailyCatalogSelection.allocate(trip(n),candidates,rules,12,10);
            assertEquals(n,days.size());
            var ids=days.stream().flatMap(d->d.candidates().stream()).map(CatalogPlace::externalId).toList();
            assertEquals(Math.min(72,n*12),ids.size());
            assertEquals(ids.size(),new HashSet<>(ids).size());
            assertTrue(days.stream().allMatch(d->d.candidates().size()<=12));
            assertEquals(n>7?2:1,DailyCatalogSelection.groups(days).size());
            assertTrue(DailyCatalogSelection.groups(days).stream().allMatch(g->g.size()<=7));
        }
    }
    @Test void onlyExactDateAndCanonicalIdCanBeReturned() {
        var date=r.startDate();
        var sent=List.of(new DailyCatalogSelection.Day(date,List.of(a),1));
        var selected=DailyCatalogSelection.parse(response(date.toString(),"a","причина"),sent,JSON);
        assertEquals(a.externalId(),selected.get(date).getFirst().externalId());
        assertThrows(AiResponseException.class,()->DailyCatalogSelection.parse(response(r.endDate().toString(),"a","x"),sent,JSON));
        assertThrows(AiResponseException.class,()->DailyCatalogSelection.parse(response(date.toString(),"b","x"),sent,JSON));
        assertThrows(AiResponseException.class,()->DailyCatalogSelection.parse(response(date.toString(),"a","😀".repeat(241)),sent,JSON));
        assertDoesNotThrow(()->DailyCatalogSelection.parse(response(date.toString(),"a","😀".repeat(240)),sent,JSON));
        assertThrows(AiResponseException.class,()->DailyCatalogSelection.parse(response(date.toString(),"a","x").replace("\"comment\":\"x\"","\"comment\":\"x\",\"price\":0"),sent,JSON));
    }
    @Test void missingDuplicateDateAndForeignDayIdRejectTheWholeGroup() {
        var sent=List.of(new DailyCatalogSelection.Day(r.startDate(),List.of(a),3),
                new DailyCatalogSelection.Day(r.endDate(),List.of(b),3));
        var first=Map.of("date",r.startDate().toString(),"points",List.of(Map.of("dgis_id","b","comment","")));
        var last=Map.of("date",r.endDate().toString(),"points",List.of(Map.of("dgis_id","a","comment","")));
        for(var days:List.of(List.of(first),List.of(first,first),List.of(first,last))) {
            var raw=JSON.writeValueAsString(Map.of("days",days));
            assertThrows(AiResponseException.class,()->DailyCatalogSelection.parse(raw,sent,JSON));
        }
        var empty=JSON.writeValueAsString(Map.of("days",List.of(
                Map.of("date",r.startDate().toString(),"points",List.of()),
                Map.of("date",r.endDate().toString(),"points",List.of()))));
        assertEquals(2,DailyCatalogSelection.parse(empty,sent,JSON).size());
    }
    @Test void serverDoesNotMoveSelectedPlaceToEmptyEarlierDay() {
        var raw=rules.buildByDay(r,Map.of(r.endDate(),List.of(b)),SelectionMode.AI,List.of());
        var route=new AiRouteValidator(JSON,25).validateCatalog(raw,r,CatalogCandidates.index(List.of(b)));
        assertTrue(route.days().getFirst().points().isEmpty());
        assertEquals("b",route.days().getLast().points().getFirst().dgisId());
        assertTrue(raw.contains("DAY_NOT_BUILT"));
    }
    @Test void promptExposesDateScopedIdsAndDoesNotExposePrivateFields() {
        var prompt=new RoutePromptBuilder().dailyUserPrompt(r,List.of(
                new DailyCatalogSelection.Day(r.startDate(),List.of(a),2),
                new DailyCatalogSelection.Day(r.endDate(),List.of(b),2)),null);
        var days=JSON.readTree(prompt).get("days");
        assertEquals("a",days.get(0).get("candidates").get(0).get("id").asString());
        assertEquals("b",days.get(1).get("candidates").get(0).get("id").asString());
        assertFalse(prompt.contains("Тестовый адрес"));assertFalse(prompt.contains("example.invalid"));
    }
    @Test void knownEmptyDayDoesNotCauseAProviderRequest() {
        var days=DailyCatalogSelection.allocate(r,List.of(onlyOn(a,r.endDate())),rules,12,10);
        assertTrue(days.getFirst().candidates().isEmpty());
        assertEquals(List.of(days.getLast()),DailyCatalogSelection.groups(days).getFirst());
    }
}
