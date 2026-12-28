package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.BudgetBreakdown;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.*;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.security.*;
import java.nio.charset.StandardCharsets;

@Service
public class BudgetRecalculator {
    private final TripRepository trips;
    private final RoutePointRepository points;
    private final ExpenseRepository expenses;
    private final BudgetSnapshotRepository snapshots;
    private final BudgetLimitsStore limits;
    private final JsonMapper json;

    public BudgetRecalculator(TripRepository trips,RoutePointRepository points,DayPlanRepository days,
                              ExpenseRepository expenses,BudgetSnapshotRepository snapshots,JsonMapper json,
                              BudgetLimitsStore limits) {
        this.trips=trips;this.points=points;this.expenses=expenses;this.snapshots=snapshots;this.json=json;this.limits=limits;
    }

    public record BudgetCalculation(BudgetSnapshot snapshot,BudgetState state,boolean requiresOwnerConfirmation,
                                    String revision,BudgetBreakdown breakdown,List<String> warnings) {}

    @Transactional
    public BudgetSnapshot recalculate(Long tripId,boolean force) { return recalculateDetailed(tripId,force).snapshot(); }
    @Transactional
    public BudgetSnapshot recalculateSnapshot(Long tripId,boolean force) { return recalculateDetailed(tripId,force).snapshot(); }

    @Transactional
    public BudgetCalculation recalculateDetailed(Long tripId,boolean force) {
        Trip trip=trips.findByIdForUpdate(tripId).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        var breakdown=BudgetMath.calculate(trip,points.findByDayPlanTripIdOrderByOrder(tripId),
                expenses.findByTripIdOrderByCreatedAtDesc(tripId),limits.find(tripId));
        BigDecimal total=BudgetMath.money(trip.getBudget());
        String revision=revisionOf(trip,breakdown);
        var state=BudgetState.of(breakdown.forecast(),total);
        if (state!=BudgetState.ORANGE || !revision.equals(trip.getBudgetConfirmedSignature())) {
            trip.setBudgetConfirmedAt(null);trip.setBudgetConfirmedSignature(null);
        }
        boolean requiresConfirmation=state==BudgetState.ORANGE && trip.getBudgetConfirmedAt()==null;
        var warnings=warnings(breakdown,state,requiresConfirmation,total);
        Map<String,Object> details=details(breakdown,state,warnings,revision);
        BigDecimal remaining=total.subtract(breakdown.factTotal());
        String serialized=json.writeValueAsString(details);
        var last=snapshots.findFirstByTripIdOrderByIdDesc(tripId);
        BudgetSnapshot snapshot;
        if (!force && last.isPresent() && total.compareTo(last.get().getTotalBudget())==0
                && breakdown.forecast().compareTo(last.get().getPlannedExpenses())==0
                && remaining.compareTo(last.get().getRemaining())==0 && last.get().getDetails()!=null && json.readTree(serialized).equals(json.readTree(last.get().getDetails()))) snapshot=last.get();
        else {
            snapshot=new BudgetSnapshot();
            snapshot.setTripId(tripId);snapshot.setTotalBudget(total);snapshot.setPlannedExpenses(breakdown.forecast());
            snapshot.setRemaining(remaining);snapshot.setDetails(serialized);snapshot.setCalculatedAt(LocalDateTime.now(ZoneOffset.UTC));
            snapshot=snapshots.save(snapshot);
        }
        trip.setBudgetState(state);
        trips.save(trip);
        return new BudgetCalculation(snapshot,state,requiresConfirmation,revision,breakdown,warnings);
    }

    @Transactional(readOnly=true)
    public boolean hasLinkedExpenses(Long pointId,BudgetArticleKind kind) {
        return expenses.existsByRoutePointIdAndArticleKind(pointId,kind);
    }

    private Map<String,Object> details(BudgetBreakdown b,BudgetState state,List<String> warnings,String revision) {
        Map<String,Object> result=new LinkedHashMap<>();
        var planned=new LinkedHashMap<String,BigDecimal>();var fact=new LinkedHashMap<String,BigDecimal>();
        var unknown=new LinkedHashMap<String,Integer>();
        b.categories().forEach((key,value)->{
            planned.put(key.name(),value.plannedKnown());fact.put(key.name(),value.fact());unknown.put(key.name(),value.unknownParts());
        });
        int known=b.confirmedParts()+b.approximateParts();
        result.put("plannedByCategory",planned);result.put("unknownByCategory",unknown);result.put("factByCategory",fact);
        result.put("plannedKnown",b.plannedKnown());result.put("factTotal",b.factTotal());result.put("forecast",b.forecast());
        result.put("knownArticles",known);result.put("unknownArticles",b.unknownParts());
        result.put("knownShares",known+b.unknownParts()==0?"0 из 0 статей":"Известно "+known+" из "+(known+b.unknownParts())+" статей");
        result.put("state",state.name());result.put("warnings",warnings);result.put("revision",revision);result.put("breakdown",b);
        return result;
    }

    private List<String> warnings(BudgetBreakdown b,BudgetState state,boolean confirmation,BigDecimal total) {
        List<String> warnings=new ArrayList<>();
        if (b.unknownParts()>0) warnings.add("COST_UNKNOWN: нет суммы для "+b.unknownParts()+" плановых частей");
        if (!b.forecastComplete()) warnings.add("FORECAST_INCOMPLETE: нельзя гарантировать соблюдение бюджета");
        if (b.approximateParts()>0) warnings.add("COST_APPROXIMATE: часть плановых сумм приблизительная");
        if (b.excludedCurrencyExpenses()>0) warnings.add("CURRENCY_MISMATCH: расходы в другой валюте не суммируются; конвертация отсутствует");
        switch(state) {
            case RED -> warnings.add("BUDGET_EXCEEDED: учтённые расходы превышают лимит более чем на 10%");
            case ORANGE -> warnings.add(confirmation?"BUDGET_EXCEEDED: требуется подтверждение владельца":"Превышение до 10% подтверждено");
            case YELLOW -> warnings.add("Использовано больше 90% бюджета по учтённым суммам");
            case GREEN -> { if(b.forecastComplete() && b.approximateParts()==0) warnings.add("Резерв бюджета доступен по учтённым статьям"); }
        }
        BigDecimal capSum=BigDecimal.ZERO;
        for(var e:b.categories().entrySet()) {
            var c=e.getValue();
            if(c.limit()!=null) capSum=capSum.add(c.limit());
            if(c.exceedsLimit()) warnings.add("CATEGORY_LIMIT_EXCEEDED: "+e.getKey().name());
        }
        if(capSum.compareTo(total)>0) warnings.add("CATEGORY_LIMITS_ABOVE_TOTAL: сумма лимитов категорий больше общего бюджета");
        warnings.add("Бюджет маршрута включает питание, городской транспорт, входные билеты и развлечения. Проживание и билеты до города и обратно не входят в расчёт.");
        return List.copyOf(warnings);
    }

    String revisionOf(Trip trip,BudgetBreakdown breakdown) {
        return hash(BudgetMath.money(trip.getBudget()).toPlainString()+"|"+json.writeValueAsString(breakdown));
    }

    private String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
