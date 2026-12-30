package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.integration.catalog.*;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualScheduleTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final LocalDate DATE=LocalDate.of(2027,5,10);
    private static final BigDecimal LAT=new BigDecimal("55.790000"),LON=new BigDecimal("49.100000");

    private RouteGenerationRequest request(List<LocalDate> rest,LocalTime arrival,LocalTime departure) {
        return new RouteGenerationRequest(1L,"Казань",LAT,LON,"Europe/Moscow",DATE,DATE.plusDays(1),
                new BigDecimal("10000"),1,1,0,"RUB",List.of(),
                new RoutePreferences(Pace.MODERATE,false,10,"WALK",PacePolicy.MODERATE),
                false,null,new PlanningConstraints(arrival,departure,List.of(),false,TripLogistics.EMPTY,null,rest));
    }
    private RoutePoint point(long id,String start,String end) {
        var p=new RoutePoint();p.setId(id);p.setOrderIndex((int)id);p.setName("Музей "+id);
        p.setType(PointType.ATTRACTION);p.setSource(PointSource.SERVER);p.setDgisId("museum-"+id);
        p.setLatitude(LAT);p.setLongitude(LON);p.setCatalogVerifiedAt(DATE.minusDays(1).atStartOfDay());
        p.setStartTime(LocalTime.parse(start));p.setEndTime(LocalTime.parse(end));return p;
    }
    private CatalogPlace catalog(String id) {
        return new CatalogPlace(id,"Музей "+id,"Адрес",LAT,LON,null,null,List.of("Музеи"),List.of(),"branch");
    }

    @Test
    void restDaysNormalizeRoundtripAndRejectDuplicateOrOutOfRange() {
        var dates=List.of(DATE.plusDays(1),DATE);
        assertEquals(List.of(DATE,DATE.plusDays(1)),RestDays.read(RestDays.write(dates)));
        assertEquals(List.of(),RestDays.read(null));
        assertNull(RestDays.write(List.of()));
        assertThrows(IllegalArgumentException.class,()->RestDays.normalize(List.of(DATE,DATE)));
        assertThrows(IllegalArgumentException.class,()->RestDays.validate(List.of(DATE.minusDays(1)),DATE,DATE.plusDays(1)));
    }

    @Test
    void olderJobPayloadDefaultsToNoRestDays() {
        var c=JSON.readValue("{\"requiredIds\":[],\"allowRevisit\":false}",PlanningConstraints.class);
        assertEquals(List.of(),c.restDays());
        var r=request(List.of(DATE),null,null);
        var roundtrip=JSON.readValue(JSON.writeValueAsString(r),RouteGenerationRequest.class);
        assertEquals(List.of(DATE),roundtrip.constraints().restDays());
    }

    @Test
    void restDayIsEmptyAndExcludedFromMinimumAndCandidateAllocation() {
        var r=request(List.of(DATE),null,null);
        var candidates=List.of(catalog("a"),catalog("b"));
        var raw=new ServerRulesRouteBuilder().build(r,candidates);
        var validated=new AiRouteValidator(JSON,25).validateCatalog(raw,r,CatalogCandidates.index(candidates));
        assertEquals("День отдыха",validated.days().getFirst().title());
        assertTrue(validated.days().getFirst().points().isEmpty());
        assertEquals(2,validated.days().getLast().points().size());
        assertFalse(validated.problems().stream().anyMatch(x->x.contains(DATE.toString())));
        var prompt=JSON.readTree(new RoutePromptBuilder().userPrompt(r,candidates,null));
        assertEquals(1,prompt.path("days").asInt());
    }

    @Test
    void allRestDaysRejectGeneration() {
        var r=request(List.of(DATE,DATE.plusDays(1)),null,null);
        assertThrows(AiResponseException.class,()->new ServerRulesRouteBuilder().build(r,List.of(catalog("a"))));
    }

    @Test
    void validatorRejectsVisitsOnRestDay() {
        var normal=request(List.of(),null,null);
        var candidates=List.of(catalog("a"),catalog("b"));
        var raw=new ServerRulesRouteBuilder().build(normal,candidates);
        var rest=request(List.of(DATE),null,null);
        assertThrows(AiResponseException.class,()->new AiRouteValidator(JSON,25).validateCatalog(raw,rest,CatalogCandidates.index(candidates)));
    }

    @Test
    void manualScheduleChecksGapAndBufferAndArrivalWindow() {
        var a=point(1,"10:00","11:00");var b=point(2,"11:30","12:30");
        b.setTransportMode(TransportMode.WALK);b.setTransportMinutes(20);
        var r=request(List.of(),null,null);
        assertTrue(ManualSchedule.validate(r,DATE,List.of(a,b)).feasible());
        b.setStartTime(LocalTime.of(11,29));
        assertThrows(ConflictException.class,()->ManualSchedule.validate(r,DATE,List.of(a,b)));
        b.setStartTime(LocalTime.of(11,30));b.setTransportMinutes(null);
        assertThrows(ConflictException.class,()->ManualSchedule.validate(r,DATE,List.of(a,b)));
        assertThrows(ConflictException.class,()->ManualSchedule.validate(request(List.of(),LocalTime.of(11,0),null),DATE,List.of(a)));
    }

    @Test
    void confirmedOpeningSnapshotRejectsClosedWindowEvenWithConsent() {
        var a=point(1,"10:00","11:00");
        var hours=new CatalogOpeningHours(Map.of(DATE.getDayOfWeek(),List.of(
                new CatalogOpeningHours.Interval(600,720),new CatalogOpeningHours.Interval(780,1080))),Map.of(),null,null);
        a.setOpeningWindows(OpeningWindowSnapshot.capture(hours,DATE));
        assertTrue(ManualSchedule.verifyHours(a,DATE,LocalTime.of(13,0),LocalTime.of(14,0),false));
        assertThrows(ConflictException.class,()->ManualSchedule.verifyHours(a,DATE,LocalTime.of(11,30),LocalTime.of(13,30),true));
        assertNull(OpeningWindowSnapshot.read(a.openingWindows(),DATE.plusDays(1)));
    }

    @Test
    void legacyHoursOnlyCoverOldSlotAndRequireExplicitConsentOtherwise() {
        var a=point(1,"10:00","11:00");a.setOpeningHoursChecked(true);
        assertTrue(ManualSchedule.verifyHours(a,DATE,LocalTime.of(10,15),LocalTime.of(10,45),false));
        assertThrows(ConflictException.class,()->ManualSchedule.verifyHours(a,DATE,LocalTime.of(11,0),LocalTime.of(12,0),false));
        assertFalse(ManualSchedule.verifyHours(a,DATE,LocalTime.of(11,0),LocalTime.of(12,0),true));
    }

    @Test
    void fixedTimePreventsPartialReplacementWithoutPinning() {
        var a=point(1,"10:00","11:00");a.setFixedTime(true);
        assertFalse(a.isPinned());assertTrue(PartialRoutePlanner.protectedVisit(a));
        assertFalse(PartialRoutePlanner.canAttempt(List.of(a),DATE,DATE.minusDays(1).atStartOfDay()));
        a.setFixedTime(false);assertFalse(PartialRoutePlanner.protectedVisit(a));
        assertTrue(PartialRoutePlanner.canAttempt(List.of(a),DATE,DATE.minusDays(1).atStartOfDay()));
    }

    @Test
    void timesMustBeIncreasingAndMinutePrecise() {
        assertThrows(BadRequestException.class,()->ManualSchedule.validateTimes(LocalTime.NOON,LocalTime.NOON));
        assertThrows(BadRequestException.class,()->ManualSchedule.validateTimes(LocalTime.of(10,0,1),LocalTime.NOON));
        assertThrows(BadRequestException.class,()->ManualSchedule.validateTimes(null,LocalTime.NOON));
    }
}
