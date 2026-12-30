package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.ConflictException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualPlaceInsertionTest {
    private static final LocalDate DATE=LocalDate.of(2027,5,10);
    private static final LocalDateTime NOW=DATE.minusDays(1).atStartOfDay();
    private static final BigDecimal LAT=new BigDecimal("55.790000"),LON=new BigDecimal("49.100000");

    private RouteGenerationRequest request(DailyPlanningSettings daily,List<LocalDate> rest) {
        return new RouteGenerationRequest(1L,"Казань",LAT,LON,"Europe/Moscow",DATE,DATE.plusDays(1),
                new BigDecimal("10000"),1,1,0,"RUB",List.of(),
                new RoutePreferences(Pace.MODERATE,false,10,"WALK",PacePolicy.MODERATE),false,null,
                new PlanningConstraints(null,null,List.of(),false,TripLogistics.EMPTY,daily,rest));
    }
    private RoutePoint point(long id,String start,String end) {
        var p=new RoutePoint();p.setId(id);p.setOrderIndex((int)id);p.setName("Музей "+id);p.setType(PointType.ATTRACTION);
        p.setLatitude(LAT);p.setLongitude(LON);p.setDgisId("museum-"+id);p.setCatalogVerifiedAt(NOW);
        p.setStartTime(LocalTime.parse(start));p.setEndTime(LocalTime.parse(end));
        if(id>1) {p.setTransportMode(TransportMode.METRO);p.setTransportMinutes(12);}
        return p;
    }
    private ManualPlaceInsertion.Plan plan(List<RoutePoint> existing,RoutePoint candidate,boolean consent) {
        return ManualPlaceInsertion.plan(request(null,List.of()),DATE,existing,candidate,Set.of(),false,null,NOW,consent);
    }

    @Test
    void insertsBetweenWithoutMutatingExistingPoints() {
        var a=point(1,"10:00","11:00");var b=point(2,"13:00","14:00");var c=point(3,"16:00","17:00");
        b.setFixedTime(true);b.setCostEstimate(new BigDecimal("500"));c.setTransportCost(new BigDecimal("100"));
        var added=point(4,"11:30","12:00");
        var plan=plan(List.of(a,b,c),added,true);
        assertEquals(1,plan.index());assertEquals("WALK",plan.incoming().mode());assertEquals("WALK",plan.outgoing().mode());
        assertEquals(TransportMode.METRO,b.getTransportMode());assertEquals(12,b.getTransportMinutes());
        assertEquals(new BigDecimal("500"),b.getCostEstimate());assertTrue(b.isFixedTime());
        assertEquals(new BigDecimal("100"),c.getTransportCost());assertEquals(3,c.getOrderIndex());
        assertFalse(plan.openingHoursChecked());assertTrue(plan.warnings().contains("OPENING_HOURS_UNVERIFIED"));
    }

    @Test
    void firstAndLastUseOnlyAffectedLegs() {
        var existing=point(1,"12:00","13:00");
        var first=plan(List.of(existing),point(2,"09:30","10:30"),true);
        assertEquals(0,first.index());assertNull(first.incoming());assertNotNull(first.outgoing());
        var last=plan(List.of(existing),point(2,"14:00","15:00"),true);
        assertEquals(1,last.index());assertNotNull(last.incoming());assertNull(last.outgoing());
    }

    @Test
    void verifiesKnownHoursAndRejectsClosedEvenWithConsent() {
        var candidate=point(1,"10:00","11:00");
        candidate.setOpeningWindows("{\"date\":\"2027-05-10\",\"intervals\":[{\"start\":540,\"end\":720}]}");
        assertTrue(plan(List.of(),candidate,false).openingHoursChecked());
        candidate.setOpeningWindows("{\"date\":\"2027-05-10\",\"intervals\":[]}");
        assertThrows(ConflictException.class,()->plan(List.of(),candidate,true));
    }

    @Test
    void unknownHoursRequireExplicitConsent() {
        assertThrows(ConflictException.class,()->plan(List.of(),point(1,"10:00","11:00"),false));
    }

    @Test
    void overlapAndInsufficientRoadTimeAreRejected() {
        var a=point(1,"10:00","11:00");var b=point(2,"13:00","14:00");
        assertThrows(ConflictException.class,()->plan(List.of(a,b),point(3,"10:30","11:30"),true));
        assertThrows(ConflictException.class,()->plan(List.of(a,b),point(3,"11:00","12:00"),true));
        assertEquals(12,b.getTransportMinutes());
    }

    @Test
    void rejectsBookedManualPricedOrLinkedRoad() {
        var a=point(1,"10:00","11:00");var b=point(2,"13:00","14:00");var candidate=point(3,"11:30","12:00");
        b.setBooking(BudgetArticleKind.TRANSPORT,new BookingDetails(BookingDetails.Kind.TICKET,
                BookingDetails.Status.PURCHASED,1,"Билет",null,null));
        assertThrows(ConflictException.class,()->plan(List.of(a,b),candidate,true));
        b.setBooking(BudgetArticleKind.TRANSPORT,null);
        b.setManualTransport(true);
        assertThrows(ConflictException.class,()->plan(List.of(a,b),candidate,true));
        b.setManualTransport(false);b.setTransportCost(BigDecimal.ZERO);
        assertThrows(ConflictException.class,()->plan(List.of(a,b),candidate,true));
        b.setTransportCost(null);
        assertThrows(ConflictException.class,()->ManualPlaceInsertion.plan(request(null,List.of()),DATE,List.of(a,b),candidate,
                Set.of(b.getId()),false,null,NOW,true));
    }

    @Test
    void rejectsPastRestAndBookedLogistics() {
        var candidate=point(1,"10:00","11:00");
        assertThrows(ConflictException.class,()->ManualPlaceInsertion.plan(request(null,List.of(DATE)),DATE,List.of(),
                candidate,Set.of(),false,null,NOW,true));
        assertThrows(ConflictException.class,()->ManualPlaceInsertion.plan(request(null,List.of()),DATE,List.of(),
                candidate,Set.of(),true,null,NOW,true));
        assertThrows(ConflictException.class,()->ManualPlaceInsertion.plan(request(null,List.of()),DATE,List.of(),
                candidate,Set.of(),false,null,DATE.plusDays(1).atStartOfDay(),true));
    }

    @Test
    void protectsAlreadyStartedRoad() {
        var a=point(1,"10:00","11:00");var b=point(2,"13:00","14:00");
        assertThrows(ConflictException.class,()->ManualPlaceInsertion.plan(request(null,List.of()),DATE,List.of(a,b),
                point(3,"11:30","12:00"),Set.of(),false,null,DATE.atTime(11,5),true));
    }

    @Test
    void preservesMealsAndRejectsLossOfMealWindow() {
        var meal=new DailyPlanningSettings.Meal(DailyPlanningSettings.MealKind.LUNCH,
                DailyPlanningSettings.MealMode.BREAK,LocalTime.NOON,LocalTime.of(13,0),60,null,null);
        var r=request(new DailyPlanningSettings(List.of(),List.of(meal)),List.of());
        var a=point(1,"10:00","11:00");
        var old=DailyAgenda.fromPoints(r,DATE,List.of(a));
        var good=ManualPlaceInsertion.plan(r,DATE,List.of(a),point(2,"14:00","15:00"),
                Set.of(),false,old,NOW,true);
        assertEquals(1,good.agenda().mealCount());assertEquals(LocalTime.NOON,good.agenda().blocks().getFirst().start());
        assertThrows(ConflictException.class,()->ManualPlaceInsertion.plan(r,DATE,List.of(a),point(2,"12:00","13:00"),
                Set.of(),false,old,NOW,true));
    }

    @Test
    void rejectsExistingVisitWithoutSchedule() {
        var a=point(1,"10:00","11:00");a.setStartTime(null);
        assertThrows(ConflictException.class,()->plan(List.of(a),point(2,"14:00","15:00"),true));
    }
}
