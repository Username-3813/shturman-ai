package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.BudgetOptimizationPreviewResponse;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.*;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class BudgetOptimizationService {
    private final TripRepository trips;
    private final TripAccessService access;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final ExpenseRepository expenses;
    private final BudgetLimitsStore limits;
    private final BudgetRecalculator calculator;
    private final BudgetOptimizationStore store;
    private final AuditService audit;
    private final JsonMapper json;

    public BudgetOptimizationService(TripRepository trips,TripAccessService access,DayPlanRepository days,
            RoutePointRepository points,ExpenseRepository expenses,BudgetLimitsStore limits,BudgetRecalculator calculator,
            BudgetOptimizationStore store,AuditService audit,JsonMapper json) {
        this.trips=trips;this.access=access;this.days=days;this.points=points;this.expenses=expenses;
        this.limits=limits;this.calculator=calculator;this.store=store;this.audit=audit;this.json=json;
    }
    private record Current(List<DayPlan> days,List<RoutePoint> points,List<Expense> expenses,
                           Map<BudgetCategory,BigDecimal> limits,String revision,BudgetOptimizationPlanner.Plan plan) {}

    @Transactional(readOnly=true)
    public BudgetOptimizationPreviewResponse find(Long owner,Long tripId) {
        access.editable(owner,tripId);
        var row=store.find(tripId);
        return row==null?null:response(tripId,row);
    }

    @Transactional
    public BudgetOptimizationPreviewResponse preview(Long owner,Long tripId,Long expectedVersion,Integer maxSkips) {
        var trip=lock(owner,tripId);
        editable(trip);CatalogPointService.checkVersion(trip,expectedVersion);
        int max=maxSkips==null?3:maxSkips;
        if(max<1 || max>BudgetOptimizationPlanner.MAX_SKIPS) throw new BadRequestException("maxSkips: от 1 до 10");
        var current=current(trip,max);
        String payload=json.writeValueAsString(current.plan());
        var previous=store.find(tripId);
        Instant now=Instant.now();
        if(previous!=null && previous.version()==trip.getVersion().longValue() && previous.revision().equals(current.revision())
                && previous.state().equals("READY") && previous.expires().isAfter(now) && previous.payload().equals(payload))
            return response(tripId,previous);
        var row=new BudgetOptimizationStore.Row(UUID.randomUUID(),trip.getVersion(),current.revision(),"READY",now,now.plusSeconds(900),payload,null);
        store.put(tripId,row);
        return response(tripId,row);
    }

    @Transactional
    public BudgetOptimizationPreviewResponse confirm(Long owner,Long tripId,UUID id,Long expectedVersion,String expectedRevision) {
        var trip=lock(owner,tripId);
        var row=matching(tripId,id,expectedVersion,expectedRevision);
        if(row.state().equals("APPLIED")) return response(tripId,row);
        ready(row);editable(trip);CatalogPointService.checkVersion(trip,expectedVersion);
        var saved=json.readValue(row.payload(),BudgetOptimizationPlanner.Plan.class);
        if(saved.removals().isEmpty()) throw new BadRequestException("В предложении нет безопасных изменений");
        var current=current(trip,saved.maxSkips());
        if(!row.revision().equals(current.revision()) || !row.payload().equals(json.writeValueAsString(current.plan())))
            throw new RouteChangedException("Маршрут, расходы или условия оптимизации изменились. Создай новое предложение");
        Set<Long> removed=saved.removals().stream().map(BudgetOptimizationPlanner.Removal::pointId).collect(Collectors.toSet());
        points.deleteAll(current.points().stream().filter(p->removed.contains(p.getId())).toList());
        Map<Long,BudgetOptimizationPlanner.DayChange> changes=saved.dayChanges().stream()
                .collect(Collectors.toMap(BudgetOptimizationPlanner.DayChange::dayId,c->c));
        for(var day:current.days()) {
            var change=changes.get(day.getId());
            if(change!=null) { day.setTitle(change.title());day.setSummary(change.summary()); }
        }
        trip.touchRoute();
        points.flush();
        var recalculated=calculator.recalculateDetailed(tripId,true).breakdown();
        var expected=BudgetMath.calculate(trip,current.points().stream().filter(p->!removed.contains(p.getId())).toList(),
                current.expenses(),current.limits());
        if(!calculator.revisionOf(trip,recalculated).equals(calculator.revisionOf(trip,expected)))
            throw new ConflictException("Расчёт после изменения маршрута не совпал с предложением");
        trips.flush();
        store.finish(tripId,id,"APPLIED",trip.getVersion());
        audit.record(owner,AuditEvent.ActorType.USER,"BUDGET_OPTIMIZATION_APPLIED","TRIP",tripId,
                Map.of("previewId",id.toString(),"removedPointIds",removed,"knownSavings",saved.knownSavings()));
        return response(tripId,store.find(tripId));
    }

    @Transactional
    public BudgetOptimizationPreviewResponse reject(Long owner,Long tripId,UUID id,Long expectedVersion,String expectedRevision) {
        lock(owner,tripId);
        var row=matching(tripId,id,expectedVersion,expectedRevision);
        if(row.state().equals("REJECTED")) return response(tripId,row);
        ready(row);
        store.finish(tripId,id,"REJECTED",null);
        return response(tripId,store.find(tripId));
    }

    private Trip lock(Long owner,Long tripId) {
        var trip=trips.findByIdForUpdate(tripId).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        access.editable(owner,tripId);
        return trip;
    }
    private static void editable(Trip trip) {
        if(!trip.getStatus().isRouteEditable()) throw new BusinessRuleException("Маршрут нельзя редактировать");
        if(!"RUB".equals(trip.getCurrency())) throw new BadRequestException("Оптимизация доступна для бюджета в RUB");
    }
    private Current current(Trip trip,int max) {
        var allDays=days.findByTripIdOrderByDayNumber(trip.getId());
        var allPoints=points.findByDayPlanTripIdOrderByOrder(trip.getId());
        if(allDays.size()>14 || allPoints.size()>300) throw new BadRequestException("Маршрут слишком большой для оптимизации");
        var allExpenses=expenses.findByTripIdOrderByCreatedAtDesc(trip.getId());
        var caps=limits.find(trip.getId());
        var grouped=allPoints.stream().collect(Collectors.groupingBy(RoutePoint::getDayPlanId));
        var slots=allDays.stream().map(d->new BudgetOptimizationPlanner.DaySlots(d.getId(),d.getDayNumber(),d.getDate(),
                d.getTitle(),grouped.getOrDefault(d.getId(),List.of()))).toList();
        var breakdown=BudgetMath.calculate(trip,allPoints,allExpenses,caps);
        return new Current(allDays,allPoints,allExpenses,caps,calculator.revisionOf(trip,breakdown),
                BudgetOptimizationPlanner.plan(trip,slots,allExpenses,caps,LocalDate.now(ZoneId.of(trip.getCityTimezone())),max));
    }
    private BudgetOptimizationStore.Row matching(Long trip,UUID id,Long version,String revision) {
        var row=store.find(trip);
        if(row==null || !row.id().equals(id)) throw new ConflictException("Предложение заменено или отсутствует");
        if(version==null || row.version()!=version || !row.revision().equals(revision))
            throw new RouteChangedException("Версия предложения не совпадает");
        return row;
    }
    private static void ready(BudgetOptimizationStore.Row row) {
        if(!row.state().equals("READY") || !row.expires().isAfter(Instant.now()))
            throw new ConflictException("Предложение обработано или устарело");
    }
    private BudgetOptimizationPreviewResponse response(Long trip,BudgetOptimizationStore.Row row) {
        String state=row.state().equals("READY") && !row.expires().isAfter(Instant.now())?"EXPIRED":row.state();
        return new BudgetOptimizationPreviewResponse(row.id(),trip,row.version(),row.revision(),row.created(),row.expires(),state,
                json.readValue(row.payload(),BudgetOptimizationPlanner.Plan.class),row.appliedVersion());
    }
}
