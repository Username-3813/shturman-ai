package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class BudgetOptimizationPlannerTest {
    private static final LocalDate TODAY=LocalDate.of(2026,12,24), DATE=TODAY.plusDays(2);
    private static BigDecimal money(String n) { return new BigDecimal(n); }
    private static Trip trip(String budget) {
        Trip t=new Trip();t.setBudget(money(budget));t.setStartDate(DATE);t.setEndDate(DATE.plusDays(2));
        t.setAdultsCount(2);t.setChildrenCount(1);return t;
    }
    private static RoutePoint point(long id,long day,int order,String amount) {
        RoutePoint p=new RoutePoint();p.setId(id);p.setDayPlanId(day);p.setOrderIndex(order);
        p.setName("Место "+id);p.setType(PointType.ATTRACTION);p.setSource(PointSource.SERVER);
        p.setDgisId("place"+id);p.setCatalogVerifiedAt(TODAY.atStartOfDay());
        p.setStartTime(LocalTime.of(8+order*2,0));p.setEndTime(p.getStartTime().plusHours(1));
        if(amount!=null) {
            p.setCostEstimate(money(amount));p.setCostSource(CostSource.MANUAL);
            p.setVisitPrice(new PriceTerms(PriceTerms.Quality.CONFIRMED,PriceTerms.Unit.PER_GROUP,null,"Прайс",TODAY));
        }
        return p;
    }
    private static BudgetOptimizationPlanner.DaySlots day(long id,LocalDate date,RoutePoint... points) {
        return new BudgetOptimizationPlanner.DaySlots(id,(int)id,date,"Прогулка",List.of(points));
    }
    private static BudgetOptimizationPlanner.Plan plan(String budget,int max,RoutePoint... points) {
        return BudgetOptimizationPlanner.plan(trip(budget),List.of(day(1,DATE,points)),List.of(),Map.of(),TODAY,max);
    }
    private static List<Long> removed(BudgetOptimizationPlanner.Plan p) {
        return p.removals().stream().map(BudgetOptimizationPlanner.Removal::pointId).toList();
    }
    private static void amount(String expected,BigDecimal actual) { assertEquals(0,money(expected).compareTo(actual)); }

    @Test
    void knownGroupPriceAndApproximateSavingsAreDifferentAndPreviewIsPure() {
        var a=point(1,1,1,"100");var b=point(2,1,2,"1000");var c=point(3,1,3,"300");
        c.setVisitPrice(PriceTerms.approximate(PriceTerms.Unit.PER_GROUP));
        var result=plan("150",3,a,b,c);
        assertEquals(BudgetOptimizationPlanner.Status.KNOWN_LIMITS_MET,result.status());
        assertEquals(List.of(2L,3L),removed(result));
        amount("1300",result.knownSavings());amount("1000",result.confirmedSavings());amount("300",result.approximateSavings());
        amount("100",result.after().forecast());assertTrue(result.after().forecastComplete());
        assertEquals("После оптимизации: Место 1",result.dayChanges().getFirst().summary());
        amount("1000",b.getCostEstimate());assertEquals(3,c.getOrderIndex());
    }
    @Test
    void persistedPlanRoundTripsWithDatesMoneyAndCategoryKeys() {
        var p=plan("100",3,point(1,1,1,"50"),point(2,1,2,"1000"));
        var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var restored=json.readValue(json.writeValueAsString(p),BudgetOptimizationPlanner.Plan.class);
        assertEquals(p,restored);
    }
    @Test
    void protectedTailCannotBeBypassedAndAtLeastOneVisitRemains() {
        var a=point(1,1,1,"5000");var b=point(2,1,2,"1000");var c=point(3,1,3,"100");
        c.setRequiredPlace(true);
        assertEquals(BudgetOptimizationPlanner.Status.NO_SAFE_CHANGES,plan("100",10,a,b,c).status());
        c.setRequiredPlace(false);
        var result=plan("100",10,a,b,c);
        assertEquals(List.of(2L,3L),removed(result));assertEquals(BudgetOptimizationPlanner.Status.PARTIAL_SAVINGS,result.status());
        amount("5000",result.after().forecast());
    }
    @Test
    void manualAndNonOptionalTailIsProtected() {
        var a=point(1,1,1,"100");var b=point(2,1,2,"5000");
        for (var protection:List.<java.util.function.Consumer<RoutePoint>>of(
                p->p.setPinned(true),p->p.setVisited(true),p->p.setManualTransport(true),p->p.setSource(PointSource.USER),
                p->p.setSource(PointSource.EXTERNAL),p->p.setType(PointType.FOOD),p->p.setType(PointType.TRANSPORT),
                p->p.setCatalogVerifiedAt(null))) {
            var tail=point(2,1,2,"5000");protection.accept(tail);
            assertTrue(plan("100",3,a,tail).removals().isEmpty());
        }
        assertEquals(List.of(b.getId()),removed(plan("100",3,a,b)));
    }
    @Test
    void unknownPriceNeverCreatesInventedSavingsAndRemainingUnknownIsReported() {
        var a=point(1,1,1,null);var b=point(2,1,2,null);
        var result=plan("100",3,a,b);
        assertEquals(BudgetOptimizationPlanner.Status.NO_KNOWN_EXCESS,result.status());
        assertFalse(result.after().forecastComplete());amount("0",result.knownSavings());
        b=point(2,1,2,"1000");result=plan("100",3,a,b);
        assertEquals(List.of(2L),removed(result));assertFalse(result.after().forecastComplete());
        assertEquals(1,result.after().remainingUnknownParts());amount("1000",result.knownSavings());
        assertTrue(plan("100",3,point(1,1,1,"1000"),point(2,1,2,null)).removals().isEmpty());
    }
    @Test
    void categoryLimitTriggersEvenWhenTotalFitsAndMaxSkipsIsRespected() {
        var a=point(1,1,1,"100");var b=point(2,1,2,"1000");var c=point(3,1,3,"300");
        var result=BudgetOptimizationPlanner.plan(trip("10000"),List.of(day(1,DATE,a,b,c)),List.of(),
                Map.of(BudgetCategory.TICKETS,money("100")),TODAY,1);
        assertEquals(List.of(3L),removed(result));assertEquals(BudgetOptimizationPlanner.Status.PARTIAL_SAVINGS,result.status());
        assertTrue(result.after().categories().get(BudgetCategory.TICKETS).exceedsLimit());
    }
    @Test
    void linkedAndPossiblyPrepaidVisitsAreProtected() {
        var a=point(1,1,1,"100");var b=point(2,1,2,"1000");
        var e=new Expense();e.setCategory(BudgetCategory.TICKETS);e.setAmount(money("100"));e.setRoutePointId(2L);
        e.setArticleKind(BudgetArticleKind.VISIT);
        for(Long link:Arrays.asList(2L,null)) {
            e.setRoutePointId(link);
            var result=BudgetOptimizationPlanner.plan(trip("100"),List.of(day(1,DATE,a,b)),List.of(e),Map.of(),TODAY,3);
            assertTrue(result.removals().isEmpty());amount("100",result.before().fact());
        }
    }
    @Test
    void factIsNeverRemovedAndPastOrTodayNotChanged() {
        var a=point(1,1,1,"100");var b=point(2,1,2,"1000");
        var e=new Expense();e.setCategory(BudgetCategory.FOOD);e.setAmount(money("5000"));
        var result=BudgetOptimizationPlanner.plan(trip("100"),List.of(day(1,DATE,a,b)),List.of(e),Map.of(),TODAY,3);
        assertEquals(List.of(2L),removed(result));amount("5000",result.after().fact());
        assertEquals(BudgetOptimizationPlanner.Status.PARTIAL_SAVINGS,result.status());
        assertTrue(BudgetOptimizationPlanner.plan(trip("100"),List.of(day(1,DATE,a,b)),List.of(),Map.of(),DATE,3).removals().isEmpty());
    }
    @Test
    void multipleDaysPreferLargestUsefulSavingsAndKeepSchedules() {
        var a=point(1,1,1,"100");var b=point(2,1,2,"400");
        var c=point(3,2,1,"100");var d=point(4,2,2,"1000");
        var result=BudgetOptimizationPlanner.plan(trip("600"),List.of(day(1,DATE,a,b),day(2,DATE.plusDays(1),c,d)),
                List.of(),Map.of(),TODAY,1);
        assertEquals(List.of(4L),removed(result));amount("600",result.after().forecast());
        assertEquals(LocalTime.of(10,0),c.getStartTime());assertEquals(1,result.dayChanges().size());
    }
}
