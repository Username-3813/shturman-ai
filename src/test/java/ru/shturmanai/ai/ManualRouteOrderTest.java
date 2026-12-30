package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualRouteOrderTest {
    private static final LocalDate DATE=LocalDate.of(2027,5,10);
    private static final LocalDateTime NOW=DATE.minusDays(1).atStartOfDay();
    private static final BigDecimal LAT=new BigDecimal("55.790000"),LON=new BigDecimal("49.100000");
    private static final ManualRouteOrder.Protection NONE=new ManualRouteOrder.Protection(Set.of(),Set.of(),false);
    private static final BookingDetails BOOKING=new BookingDetails(BookingDetails.Kind.TICKET,
            BookingDetails.Status.PURCHASED,1,"Музей",null,null);

    private RouteGenerationRequest request(List<LocalDate> rest,DailyPlanningSettings daily) {
        return new RouteGenerationRequest(1L,"Казань",LAT,LON,"Europe/Moscow",DATE,DATE.plusDays(1),
                new BigDecimal("10000"),1,1,0,"RUB",List.of(),
                new RoutePreferences(Pace.MODERATE,false,10,"WALK",PacePolicy.MODERATE),false,null,
                new PlanningConstraints(null,null,List.of(),false,TripLogistics.EMPTY,daily,rest));
    }
    private RoutePoint point(long id,long day,int index,String start,String end) {
        var p=new RoutePoint();p.setId(id);p.setDayPlanId(day);p.setOrderIndex(index);
        p.setName("Музей "+id);p.setType(PointType.ATTRACTION);p.setSource(PointSource.SERVER);
        p.setLatitude(LAT);p.setLongitude(LON);p.setDgisId("museum-"+id);p.setCatalogVerifiedAt(NOW);
        p.setStartTime(LocalTime.parse(start));p.setEndTime(LocalTime.parse(end));p.setDurationMinutes(60);
        if(index>1) {p.setTransportMode(TransportMode.METRO);p.setTransportMinutes(20);}
        return p;
    }
    private ManualRouteOrder.DayState day(long id,RoutePoint... points) {
        return new ManualRouteOrder.DayState(id,DATE.plusDays(id-1),List.of(points));
    }
    private ManualRouteOrder.Slot slot(long id) {return new ManualRouteOrder.Slot(id,null,null);}
    private ManualRouteOrder.Slot slot(long id,String start,String end) {
        return new ManualRouteOrder.Slot(id,LocalTime.parse(start),LocalTime.parse(end));
    }
    private ManualRouteOrder.DayOrder order(long day,ManualRouteOrder.Slot... points) {
        return new ManualRouteOrder.DayOrder(day,List.of(points));
    }
    private ManualRouteOrder.Plan plan(List<ManualRouteOrder.DayState> current,List<ManualRouteOrder.DayOrder> next,
            ManualRouteOrder.Protection protection,boolean consent) {
        return ManualRouteOrder.plan(request(List.of(),null),current,next,protection,List.of(),NOW,consent);
    }
    private void apply(ManualRouteOrder.Plan plan) {plan.days().forEach(d->d.visits().forEach(ManualRouteOrder.Visit::apply));}

    @Test
    void swapsVisitsAndReestimatesOnlyChangedLegs() {
        var a=point(1,1,1,"10:00","11:00");var b=point(2,1,2,"12:00","13:00");
        var c=point(3,1,3,"14:00","15:00");c.setTransportMinutes(22);
        a.setCostEstimate(new BigDecimal("500.00"));a.setCostSource(CostSource.MANUAL);
        var plan=plan(List.of(day(1,a,b,c)),List.of(order(1,slot(2,"10:00","11:00"),slot(1,"12:00","13:00"),slot(3))),NONE,true);
        assertEquals(1,a.getOrderIndex());assertEquals(20,b.getTransportMinutes()); // план не пишет сущности
        apply(plan);
        assertEquals(2,a.getOrderIndex());assertEquals(1,b.getOrderIndex());assertEquals(3,c.getOrderIndex());
        assertNull(b.getTransportMode());assertNull(b.getTransportMinutes());
        assertEquals(TransportMode.WALK,a.getTransportMode());assertEquals(1,a.getTransportMinutes());
        assertEquals(1,c.getTransportMinutes());assertNull(a.getTransportCost());
        assertEquals(new BigDecimal("500.00"),a.getCostEstimate());assertEquals(CostSource.MANUAL,a.getCostSource());
        assertTrue(a.isFixedTime());assertTrue(b.isFixedTime());assertFalse(c.isFixedTime());
    }

    @Test
    void movesBetweenDaysWithoutCopyingOrReusingOpeningProof() {
        var a=point(1,1,1,"10:00","11:00");var b=point(2,1,2,"12:00","13:00");var c=point(3,2,1,"10:00","11:00");
        b.setRequiredPlace(true);b.setPinned(true);b.setOpeningHoursChecked(true);
        var hours=new CatalogOpeningHours(Map.of(DATE.getDayOfWeek(),List.of(new CatalogOpeningHours.Interval(600,900))),Map.of(),null,null);
        b.setOpeningWindows(OpeningWindowSnapshot.capture(hours,DATE));
        var current=List.of(day(1,a,b),day(2,c));var desired=List.of(order(1,slot(1)),order(2,slot(3),slot(2)));
        assertThrows(ConflictException.class,()->plan(current,desired,NONE,false));
        var ready=plan(current,desired,NONE,true);
        assertEquals(1L,b.getDayPlanId());
        apply(ready);
        assertEquals(2L,b.getDayPlanId());assertEquals(2L,b.getId());assertEquals("museum-2",b.getDgisId());
        assertTrue(b.isRequiredPlace());assertTrue(b.isPinned());assertTrue(b.isFixedTime());
        assertFalse(b.isOpeningHoursChecked());assertNull(b.openingWindows());
        assertTrue(ready.warnings().contains("OPENING_HOURS_UNVERIFIED: 2"));
        assertTrue(ready.warnings().contains("TRANSPORT_ESTIMATED: 2"));
        assertFalse(a.isFixedTime());assertFalse(c.isFixedTime());
    }

    @Test
    void unchangedRoadKeepsNotePriceAndManualProtection() {
        var a=point(1,1,1,"10:00","11:00");var b=point(2,1,2,"12:00","13:00");
        b.setManualTransport(true);b.setTransportCost(new BigDecimal("55.00"));b.setTransportCostSource(CostSource.MANUAL);
        b.setTransportNote("Проверенный переезд");
        var plan=plan(List.of(day(1,a,b)),List.of(order(1,slot(1,"10:15","11:00"),slot(2))),NONE,true);
        apply(plan);assertTrue(a.isFixedTime());assertEquals(20,b.getTransportMinutes());
        assertEquals(new BigDecimal("55.00"),b.getTransportCost());
        assertEquals("Проверенный переезд",b.getTransportNote());assertTrue(b.isManualTransport());
    }

    @Test
    void rejectsDroppingDuplicatingOrIntroducingForeignPoint() {
        var a=point(1,1,1,"10:00","11:00");var b=point(2,1,2,"12:00","13:00");
        var days=List.of(day(1,a,b),day(2));
        assertThrows(BadRequestException.class,()->plan(days,List.of(order(1,slot(1)),order(2)),NONE,true));
        assertThrows(BadRequestException.class,()->plan(days,List.of(order(1,slot(1),slot(2)),order(2,slot(2))),NONE,true));
        assertThrows(BadRequestException.class,()->plan(days,List.of(order(1,slot(1)),order(2,slot(99))),NONE,true));
    }

    @Test
    void protectsFixedVisitedAndLinkedVisitFromDateChanges() {
        var a=point(1,1,1,"10:00","11:00");
        var days=List.of(day(1,a),day(2));var desired=List.of(order(1),order(2,slot(1)));
        a.setFixedTime(true);assertThrows(ConflictException.class,()->plan(days,desired,NONE,true));
        a.setFixedTime(false);a.setVisited(true);assertThrows(ConflictException.class,()->plan(days,desired,NONE,true));
        a.setVisited(false);a.setBooking(BudgetArticleKind.VISIT,BOOKING);
        assertThrows(ConflictException.class,()->plan(days,desired,NONE,true));
        a.setBooking(BudgetArticleKind.VISIT,null);
        assertThrows(ConflictException.class,()->plan(days,desired,new ManualRouteOrder.Protection(Set.of(1L),Set.of(),false),true));
        assertEquals(1L,a.getDayPlanId());
    }

    @Test
    void protectsBookedTransportAndPreviousVisitEvenIfWindowWouldFit() {
        var a=point(1,1,1,"10:00","11:00");var b=point(2,1,2,"12:00","13:00");
        var days=List.of(day(1,a,b),day(2));var desired=List.of(order(1,slot(1,"10:15","11:00"),slot(2)),order(2));
        b.setBooking(BudgetArticleKind.TRANSPORT,BOOKING);
        assertThrows(ConflictException.class,()->plan(days,desired,NONE,true));
        b.setBooking(BudgetArticleKind.TRANSPORT,null);
        assertThrows(ConflictException.class,()->plan(days,desired,new ManualRouteOrder.Protection(Set.of(),Set.of(2L),false),true));
        assertEquals(LocalTime.of(10,0),a.getStartTime());
    }

    @Test
    void cannotDiscardKnownOrManualIncomingRoad() {
        var a=point(1,1,1,"10:00","11:00");var b=point(2,1,2,"12:00","13:00");
        var days=List.of(day(1,a,b),day(2));var next=List.of(order(1,slot(1)),order(2,slot(2)));
        b.setManualTransport(true);
        assertThrows(ConflictException.class,()->plan(days,next,NONE,true));
        b.setManualTransport(false);b.setTransportCost(new BigDecimal("60"));
        assertThrows(ConflictException.class,()->plan(days,next,NONE,true));
        assertEquals(new BigDecimal("60"),b.getTransportCost());
    }

    @Test
    void rejectsOverlapAndKnownClosedHoursWithoutMutatingAnything() {
        var a=point(1,1,1,"10:00","11:00");var b=point(2,1,2,"12:00","13:00");
        var current=List.of(day(1,a,b));
        assertThrows(ConflictException.class,()->plan(current,List.of(order(1,slot(2,"10:00","11:30"),slot(1,"11:00","12:00"))),NONE,true));
        var hours=new CatalogOpeningHours(Map.of(DATE.getDayOfWeek(),List.of(new CatalogOpeningHours.Interval(600,720))),Map.of(),null,null);
        a.setOpeningWindows(OpeningWindowSnapshot.capture(hours,DATE));a.setOpeningHoursChecked(true);
        assertThrows(ConflictException.class,()->plan(current,List.of(order(1,slot(2,"10:00","11:00"),slot(1,"13:00","14:00"))),NONE,true));
        assertEquals(LocalTime.of(10,0),a.getStartTime());assertEquals(1,a.getOrderIndex());
    }

    @Test
    void protectsRestDaysAndLogisticsBookings() {
        var a=point(1,1,1,"10:00","11:00");
        var days=List.of(day(1,a),day(2));var desired=List.of(order(1),order(2,slot(1)));
        assertThrows(ConflictException.class,()->ManualRouteOrder.plan(request(List.of(DATE.plusDays(1)),null),days,desired,NONE,List.of(),NOW,true));
        assertThrows(ConflictException.class,()->plan(days,desired,new ManualRouteOrder.Protection(Set.of(),Set.of(),true),true));
        assertFalse(plan(List.of(day(1,a)),List.of(order(1,slot(1))),NONE,false).changed());
    }

    @Test
    void noNewMissingMealAllowedAndEmptyDayCanKeepMeal() {
        var a=point(1,1,1,"10:00","11:00");
        var daily=new DailyPlanningSettings(List.of(),List.of(new DailyPlanningSettings.Meal(
                DailyPlanningSettings.MealKind.LUNCH,DailyPlanningSettings.MealMode.BREAK,
                LocalTime.NOON,LocalTime.of(13,0),60,null,null)));
        var r=request(List.of(),daily);
        var current=List.of(day(1,a),day(2));
        var old=List.of(new DailyAgenda.Day(1L,DATE,1,ManualSchedule.validate(r,DATE,List.of(a))),
                new DailyAgenda.Day(2L,DATE.plusDays(1),1,ManualSchedule.validate(r,DATE.plusDays(1),List.of())));
        assertThrows(ConflictException.class,()->ManualRouteOrder.plan(r,current,
                List.of(order(1),order(2,slot(1,"12:00","13:00"))),NONE,old,NOW,true));
        var safe=ManualRouteOrder.plan(r,current,List.of(order(1),order(2,slot(1))),NONE,old,NOW,true);
        assertTrue(safe.days().getFirst().visits().isEmpty());
        assertEquals(1,safe.days().getFirst().agenda().mealCount());
    }
}
