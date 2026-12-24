package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class BudgetMathTest {
    private static BigDecimal money(String n) { return new BigDecimal(n); }
    private static void amount(String expected,BigDecimal actual) { assertEquals(0,money(expected).compareTo(actual)); }
    private Trip trip(int children) {
        Trip trip=new Trip();trip.setAdultsCount(2);trip.setChildrenCount(children);trip.normalizeGroup();return trip;
    }
    private RoutePoint point(String value,PriceTerms terms) throws Exception {
        RoutePoint p=new RoutePoint();
        var id=RoutePoint.class.getDeclaredField("id");id.setAccessible(true);id.set(p,1L);
        p.setDayPlanId(2L);p.setType(PointType.ATTRACTION);p.setName("Музей");
        p.setCostEstimate(value==null?null:money(value));p.setVisitPrice(terms);
        if(value!=null)p.setCostSource(CostSource.MANUAL);
        return p;
    }
    private PriceTerms confirmed(PriceTerms.Unit unit,BigDecimal child) {
        return new PriceTerms(PriceTerms.Quality.CONFIRMED,unit,child,"Официальный прайс",LocalDate.of(2026,1,1));
    }
    private Expense paid(String value,boolean linked,boolean settled) {
        Expense e=new Expense();e.setCategory(BudgetCategory.TICKETS);e.setAmount(money(value));
        if(linked) {e.setRoutePointId(1L);e.setArticleKind(BudgetArticleKind.VISIT);e.setSettlesArticle(settled);}
        return e;
    }
    @Test
    void confirmedAdultAndChildRates() throws Exception {
        var b=BudgetMath.calculate(trip(2),List.of(point("500",confirmed(PriceTerms.Unit.PER_PERSON,money("100")))),List.of(),Map.of());
        amount("1200",b.confirmedPlanned());assertEquals(2,b.confirmedParts());assertTrue(b.forecastComplete());
        assertEquals(100,b.completenessPercent());
    }
    @Test
    void zeroAdultPriceDoesNotImplyFreeChildren() throws Exception {
        var b=BudgetMath.calculate(trip(1),List.of(point("0",confirmed(PriceTerms.Unit.PER_PERSON,null))),List.of(),Map.of());
        assertEquals(1,b.unknownParts());assertFalse(b.forecastComplete());assertEquals(50,b.completenessPercent());
    }
    @Test
    void groupPriceOnceRegardlessOfPartySize() throws Exception {
        var b=BudgetMath.calculate(trip(3),List.of(point("400",confirmed(PriceTerms.Unit.PER_GROUP,null))),List.of(),Map.of());
        amount("400",b.forecast());assertTrue(b.forecastComplete());
    }
    @Test
    void partialPaymentsAreNotCountedTwice() throws Exception {
        var p=point("500",confirmed(PriceTerms.Unit.PER_PERSON,null));
        var b=BudgetMath.calculate(trip(0),List.of(p),List.of(paid("200",true,false),paid("100",true,false),
                paid("50",false,false)),Map.of());
        amount("350",b.factTotal());amount("700",b.unpaidKnown());amount("1050",b.forecast());
        amount("300",b.articles().getFirst().paid());
    }
    @Test
    void settledUnpricedArticleHasNoUnknownRemainingCharge() throws Exception {
        var b=BudgetMath.calculate(trip(0),List.of(point(null,PriceTerms.unknown())),List.of(paid("350",true,true)),Map.of());
        amount("350",b.forecast());assertEquals(1,b.unknownParts());assertEquals(0,b.remainingUnknownParts());
        assertTrue(b.forecastComplete());assertEquals(0,b.completenessPercent());
    }
    @Test
    void settledKnownArticleUsesFactEvenWhenBelowPlan() throws Exception {
        var b=BudgetMath.calculate(trip(0),List.of(point("500",confirmed(PriceTerms.Unit.PER_PERSON,null))),
                List.of(paid("600",true,true)),Map.of());
        amount("600",b.forecast());amount("0",b.unpaidKnown());amount("1000",b.plannedKnown());
    }
    @Test
    void categoryLimitUsesForecastAndForeignFactIsExcluded() throws Exception {
        Expense foreign=paid("999",false,false);foreign.setCurrency("USD");
        var b=BudgetMath.calculate(trip(0),List.of(point("500",PriceTerms.approximate(PriceTerms.Unit.PER_PERSON))),
                List.of(foreign,paid("0.01",false,false)),Map.of(BudgetCategory.TICKETS,money("1000")));
        amount("1000.01",b.forecast());assertTrue(b.categories().get(BudgetCategory.TICKETS).exceedsLimit());
        assertEquals(1,b.excludedCurrencyExpenses());assertFalse(b.forecastComplete());
    }
    @Test
    void emptyRouteDoesNotClaimCompleteBudget() {
        var b=BudgetMath.calculate(trip(0),List.of(),List.of(),Map.of());
        assertFalse(b.forecastComplete());assertNull(b.completenessPercent());
    }
}
