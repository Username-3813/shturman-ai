package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import ru.shturmanai.service.BudgetMath;
import ru.shturmanai.service.BudgetOptimizationPlanner;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class BookingProtectionTest {
    private static final BookingDetails BOOKING = new BookingDetails(BookingDetails.Kind.TICKET,
            BookingDetails.Status.RESERVED, 1, "Музей", "PRIVATE-REF", "PRIVATE-NOTE");
    private final RouteGenerationRequest request = CatalogGenerationTest.request("WALK", 10);
    private final LocalDate day = request.startDate();
    private final LocalDateTime before = day.minusDays(1).atStartOfDay();

    private RoutePoint point(int index, int hour) {
        var p = new RoutePoint();
        p.setId((long) index); p.setDayPlanId(1L); p.setDgisId("p" + index);
        p.setName("Место " + index); p.setType(PointType.ATTRACTION); p.setOrderIndex(index);
        p.setSource(PointSource.SERVER); p.setCatalogVerifiedAt(before);
        p.setLatitude(request.latitude()); p.setLongitude(request.longitude());
        p.setStartTime(LocalTime.of(hour, 0)); p.setEndTime(p.getStartTime().plusMinutes(90));
        if (index > 1) { p.setTransportMode(TransportMode.METRO); p.setTransportMinutes(10); }
        return p;
    }

    @Test
    void bookingValidatesFieldsAndNeverBecomesOrdinaryPointJson() {
        assertEquals(BOOKING, BookingDetails.read(BOOKING.toJson()));
        assertThrows(IllegalArgumentException.class, () -> new BookingDetails(null, BOOKING.status(), 1, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new BookingDetails(BOOKING.kind(), BOOKING.status(), 0, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new BookingDetails(BOOKING.kind(), BOOKING.status(), 21, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new BookingDetails(BOOKING.kind(), BOOKING.status(), 1, null, "line\ncode", null));
        var p = point(1,10); p.setBooking(BudgetArticleKind.VISIT, BOOKING);
        String json = JsonMapper.builder().build().writeValueAsString(p);
        assertFalse(json.contains("PRIVATE-REF"));
        assertFalse(json.contains("PRIVATE-NOTE"));
    }

    @Test
    void visitAndTransportAreIndependentFromManualPins() {
        var p = point(2,12);
        p.setBooking(BudgetArticleKind.VISIT, BOOKING);
        p.setBooking(BudgetArticleKind.TRANSPORT, BOOKING);
        assertTrue(p.hasBooking());
        assertFalse(p.isPinned());
        assertFalse(p.isManualTransport());
        p.setPinned(true);
        p.setBooking(BudgetArticleKind.VISIT, null);
        assertFalse(p.hasVisitBooking());
        assertTrue(p.hasTransportBooking());
        p.setBooking(BudgetArticleKind.TRANSPORT, null);
        assertFalse(p.hasBooking());
        assertTrue(p.isPinned());
    }

    @Test
    void bookingWindowUsesCurrentVisitAndEntireIncomingGap() {
        var a = point(1,10); var b = point(2,12);
        assertEquals(new BookingWindow(LocalTime.of(10,0),LocalTime.of(11,30),null),
                BookingWindow.of(a,null,BudgetArticleKind.VISIT));
        assertEquals(new BookingWindow(LocalTime.of(11,30),LocalTime.of(12,0),1L),
                BookingWindow.of(b,a,BudgetArticleKind.TRANSPORT));
        b.setTransportMinutes(31);
        assertThrows(IllegalArgumentException.class, () -> BookingWindow.of(b,a,BudgetArticleKind.TRANSPORT));
        b.setTransportMinutes(10); b.setTransportMode(TransportMode.WALK);
        assertThrows(IllegalArgumentException.class, () -> BookingWindow.of(b,a,BudgetArticleKind.TRANSPORT));
        assertThrows(IllegalArgumentException.class, () -> BookingWindow.of(a,null,BudgetArticleKind.TRANSPORT));
        a.setStartTime(null);
        assertThrows(IllegalArgumentException.class, () -> BookingWindow.of(a,null,BudgetArticleKind.VISIT));
    }

    @Test
    void visitBookingProtectsOnlyItsSlotButAllowsNearbySafeReplacement() {
        var a=point(1,10); var b=point(2,12);
        b.setBooking(BudgetArticleKind.VISIT,BOOKING);
        var planner = new PartialRoutePlanner();
        assertTrue(PartialRoutePlanner.protectedVisit(b));
        assertTrue(PartialRoutePlanner.canAttemptPoint(List.of(a,b),a.getId(),day,before));
        assertFalse(PartialRoutePlanner.canAttemptPoint(List.of(a,b),b.getId(),day,before));
        var visits=planner.planDay(request,day,List.of(a,b),List.of(CatalogGenerationTest.place("new","Музей","55.790000")),new HashSet<>(),before);
        assertNotNull(visits.getFirst().replacement());
        assertNull(visits.getLast().replacement());
        assertEquals(b.getStartTime(),visits.getLast().start());
    }

    @Test
    void bookedIncomingProtectsBothEndsEvenWithoutPriceOrPinnedFlag() {
        var a=point(1,10); var b=point(2,12); var c=point(3,14);
        b.setBooking(BudgetArticleKind.TRANSPORT,BOOKING);
        assertFalse(PartialRoutePlanner.canAttemptPoint(List.of(a,b,c),a.getId(),day,before));
        assertFalse(PartialRoutePlanner.canAttemptPoint(List.of(a,b,c),b.getId(),day,before));
        assertTrue(PartialRoutePlanner.canAttemptPoint(List.of(a,b,c),c.getId(),day,before));
        var visits=new PartialRoutePlanner().planDay(request,day,List.of(a,b,c),
                List.of(CatalogGenerationTest.place("new","Музей","55.790000")),new HashSet<>(),before);
        assertNull(visits.get(0).replacement());
        assertNull(visits.get(1).replacement());
        assertFalse(visits.get(1).transportChanged());
        assertNotNull(visits.get(2).replacement());
    }

    @Test
    void optimizationProtectsBookedTailAndBudgetStillUsesOnlyOrdinaryLedger() {
        var a=point(1,10); var b=point(2,12);
        b.setTransportMode(null); b.setTransportMinutes(null);
        a.setCostEstimate(new BigDecimal("100"));
        b.setCostEstimate(new BigDecimal("2000"));
        b.setBooking(BudgetArticleKind.VISIT,BOOKING);
        var trip = new Trip(); trip.setBudget(new BigDecimal("1000")); trip.setStartDate(day); trip.setEndDate(day);
        var beforePlan=BudgetMath.calculate(trip,List.of(a,b),List.of(),Map.of());
        assertEquals(0,new BigDecimal("2100").compareTo(beforePlan.forecast()));
        assertEquals(0,BigDecimal.ZERO.compareTo(beforePlan.factTotal()));
        var plan=BudgetOptimizationPlanner.plan(trip,List.of(new BudgetOptimizationPlanner.DaySlots(1L,1,day,"Музеи",List.of(a,b))),
                List.of(),Map.of(),day.minusDays(1),5);
        assertTrue(plan.removals().isEmpty());
        assertEquals("BOOKING_PROTECTED",plan.blockedTails().getFirst().reason());
        b.setBooking(BudgetArticleKind.VISIT,null);
        assertEquals(1,BudgetOptimizationPlanner.plan(trip,List.of(new BudgetOptimizationPlanner.DaySlots(1L,1,day,"Музеи",List.of(a,b))),
                List.of(),Map.of(),day.minusDays(1),5).removals().size());
    }

    @Test
    void logisticsTargetsAreExactAndPrivate() {
        var position=new TripLogistics.Position(new BigDecimal("55.79"),new BigDecimal("49.10"),"PRIVATE-ADDRESS");
        var logistics=new TripLogistics(new TripLogistics.Endpoint(position,30),null,
                List.of(new TripLogistics.Stay(day,day.plusDays(1),position,true,true)));
        var arrival=new LogisticsBookings.Target(LogisticsBookings.Scope.ARRIVAL,null);
        var stay=new LogisticsBookings.Target(LogisticsBookings.Scope.STAY,day);
        arrival.validate(logistics,LocalTime.of(10,0),null);
        stay.validate(logistics,LocalTime.of(10,0),null);
        assertThrows(IllegalArgumentException.class, () -> new LogisticsBookings.Target(LogisticsBookings.Scope.STAY,null));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsBookings.Target(LogisticsBookings.Scope.DEPARTURE,null).validate(logistics,LocalTime.of(10,0),null));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsBookings.Target(LogisticsBookings.Scope.STAY,day.plusDays(1)).validate(logistics,LocalTime.of(10,0),null));
        String state=LogisticsBookings.update(null,arrival,BOOKING);
        state=LogisticsBookings.update(state,stay,BOOKING);
        state=LogisticsBookings.update(state,arrival,BOOKING);
        assertEquals(2,LogisticsBookings.read(state).size());
        var trip=new Trip();trip.setLogistics(logistics.toJson());trip.setArrivalTime(LocalTime.of(10,0));
        trip.setLogisticsBookings(state);
        assertTrue(LogisticsBookings.sameSchedule(trip,LocalTime.of(10,0),null,logistics.withoutLabels()));
        assertFalse(LogisticsBookings.sameSchedule(trip,LocalTime.of(11,0),null,logistics));
        assertFalse(JsonMapper.builder().build().writeValueAsString(trip).contains("PRIVATE-REF"));
        state=LogisticsBookings.update(state,arrival,null);
        assertEquals(List.of(new LogisticsBookings.Entry(stay,BOOKING)),LogisticsBookings.read(state));
        assertNull(LogisticsBookings.update(state,stay,null));
    }
}
