package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.*;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.*;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class ManualScheduleService {
    private final TripService trips;
    private final TripRepository tripRepository;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final ExpenseRepository expenses;
    private final AiGenerationJobRepository jobs;
    private final PlannerProfileService profiles;
    private final BudgetRecalculator budget;

    public ManualScheduleService(TripService trips,TripRepository tripRepository,DayPlanRepository days,
            RoutePointRepository points,ExpenseRepository expenses,AiGenerationJobRepository jobs,
            PlannerProfileService profiles,BudgetRecalculator budget) {
        this.trips=trips;this.tripRepository=tripRepository;this.days=days;this.points=points;
        this.expenses=expenses;this.jobs=jobs;this.profiles=profiles;this.budget=budget;
    }

    public record Slot(Long pointId,LocalTime startTime,LocalTime endTime,Boolean fixedTime) {}
    public record Update(Long expectedRouteVersion,List<Slot> slots,Boolean allowUnverifiedHours) {}
    public record Result(Long tripId,Long dayId,Long routeVersion,List<PointResponse> points,
                         List<String> warnings) {}
    public record RestUpdate(Long expectedRouteVersion,List<LocalDate> dates,Boolean confirmClearDay) {}
    public record RestResult(Long tripId,Long routeVersion,List<LocalDate> dates) {}
    public record ReorderUpdate(Long expectedRouteVersion,List<ManualRouteOrder.DayOrder> days,Boolean allowUnverifiedHours) {}
    public record ReorderedDay(Long dayId,LocalDate date,List<PointResponse> points) {}
    public record ReorderResult(Long tripId,Long routeVersion,List<ReorderedDay> days,List<String> warnings) {}

    /** Состав всех затронутых дней изменяется одним запросом и одной транзакцией. */
    @Transactional
    public ReorderResult reorder(Long owner,Long tripId,ReorderUpdate update) {
        if(update==null || update.days()==null || update.days().isEmpty() || update.days().size()>14)
            throw new BadRequestException("Укажи от 1 до 14 затронутых дней");
        Trip trip=lock(owner,tripId,update.expectedRouteVersion());
        Set<Long> selected=new HashSet<>();
        for(var day:update.days()) {
            if(day==null || day.dayId()==null || day.dayId()<=0 || !selected.add(day.dayId()))
                throw new BadRequestException("Укажи уникальные ID дней");
        }
        var plans=days.findByTripIdOrderByDayNumber(tripId).stream().filter(d->selected.contains(d.getId())).toList();
        if(plans.size()!=selected.size()) throw new NotFoundException("День маршрута не найден");
        var current=plans.stream().map(d->new ManualRouteOrder.DayState(d.getId(),d.getDate(),
                points.findByDayPlanIdOrderByOrderIndex(d.getId()))).toList();
        Set<Long> visitExpenses=new HashSet<>(),transportExpenses=new HashSet<>();
        for(var expense:expenses.findByTripIdOrderByCreatedAtDesc(tripId)) {
            if(expense.getRoutePointId()==null) continue;
            if(expense.getArticleKind()==BudgetArticleKind.VISIT) visitExpenses.add(expense.getRoutePointId());
            else transportExpenses.add(expense.getRoutePointId());
        }
        var profile=profiles.current();
        var request=DailyPlanningService.request(trip,profile);
        var plan=ManualRouteOrder.plan(request,current,update.days(),
                new ManualRouteOrder.Protection(visitExpenses,transportExpenses,trip.hasLogisticsBookings()),
                DailyAgenda.read(trip.getDailyAgenda()),LocalDateTime.now(ZoneId.of(trip.getCityTimezone())),
                Boolean.TRUE.equals(update.allowUnverifiedHours()));
        Map<Long,DayPlan> byId=new HashMap<>();
        plans.forEach(d->byId.put(d.getId(),d));
        if(plan.changed()) {
            // До этого места план проверен полностью. Не удаляем и не создаём route_points.
            for(var day:plan.days()) day.visits().forEach(ManualRouteOrder.Visit::apply);
            for(var day:plan.days()) {
                if(!day.changed()) continue;
                var entity=byId.get(day.day().dayId());
                if(day.orderChanged()) {
                    if(day.visits().isEmpty()) entity.setTitle("Свободный день");
                    else if(day.day().points().isEmpty()) entity.setTitle("День "+entity.getDayNumber());
                    entity.setSummary(day.visits().isEmpty()?"Посещения перенесены в другие дни":"Порядок посещений изменён вручную");
                }
                if(trip.getDailyPlanning()!=null) saveAgenda(trip,entity,profile,day.agenda());
            }
            points.flush();
            days.flush();
            touch(trip);
            budget.recalculate(tripId,false);
            tripRepository.flush();
        }
        var result=plan.days().stream().sorted(Comparator.comparing(d->d.day().date()))
                .map(d->new ReorderedDay(d.day().dayId(),d.day().date(),
                        d.points().stream().map(PointResponse::from).toList())).toList();
        return new ReorderResult(tripId,trip.getVersion(),result,plan.warnings());
    }

    @Transactional
    public Result schedule(Long owner,Long tripId,Long dayId,Update update) {
        if(update==null || update.slots()==null || update.slots().isEmpty() || update.slots().size()>14)
            throw new BadRequestException("Укажи от 1 до 14 посещений");
        Trip trip=lock(owner,tripId,update.expectedRouteVersion());
        var day=days.findByIdAndTripId(dayId,tripId).orElseThrow(()->new NotFoundException("День не найден"));
        var date=day.getDate();
        if(trip.isRestDay(date)) throw new ConflictException("Сначала сними отметку дня отдыха");
        var now=LocalDateTime.now(ZoneId.of(trip.getCityTimezone()));
        if(date.isBefore(now.toLocalDate())) throw new ConflictException("Прошедший день нельзя изменить");
        var ordered=points.findByDayPlanIdOrderByOrderIndex(dayId);
        Map<Long,Slot> edits=new HashMap<>();
        for(var s:update.slots()) {
            if(s==null || s.pointId()==null || (s.startTime()==null)!=(s.endTime()==null)
                    || (s.startTime()==null && s.fixedTime()==null) || edits.putIfAbsent(s.pointId(),s)!=null)
                throw new BadRequestException("Укажи уникальные ID, оба времени или флаг фиксации");
        }
        if(!ordered.stream().map(RoutePoint::getId).toList().containsAll(edits.keySet()))
            throw new NotFoundException("Посещение не найдено в указанном дне");
        var profile=profiles.current();
        var request=DailyPlanningService.request(trip,profile);
        List<String> warnings=new ArrayList<>();
        boolean changed=false, timeChanged=false;
        Set<Long> newlyScheduled=new HashSet<>();
        for(int i=0;i<ordered.size();i++) {
            var p=ordered.get(i);
            var slot=edits.get(p.getId());
            if(slot==null) continue;
            boolean moves=slot.startTime()!=null && (!Objects.equals(slot.startTime(),p.getStartTime())
                    || !Objects.equals(slot.endTime(),p.getEndTime()));
            boolean fixed=slot.fixedTime()!=null?slot.fixedTime():moves || p.isFixedTime();
            if(!moves && fixed==p.isFixedTime()) continue;
            // Неизвестный ранее слот доступен для планирования только в будущий день.
            if(p.isVisited() || ManualSchedule.isElapsed(p,date,now))
                throw new ConflictException("Посещение уже началось или завершено");
            if(moves) {
                ManualSchedule.validateTimes(slot.startTime(),slot.endTime());
                if(date.equals(now.toLocalDate()) && !slot.startTime().isAfter(now.toLocalTime()))
                    throw new ConflictException("Новое время уже прошло");
                var next=i+1<ordered.size()?ordered.get(i+1):null;
                if(trip.hasLogisticsBookings() || p.hasBooking()
                        || budget.hasLinkedExpenses(p.getId(),BudgetArticleKind.VISIT)
                        || budget.hasLinkedExpenses(p.getId(),BudgetArticleKind.TRANSPORT)
                        || (next!=null && (next.hasTransportBooking() || next.isVisited()
                            || budget.hasLinkedExpenses(next.getId(),BudgetArticleKind.TRANSPORT))))
                    throw new ConflictException("Время связано с билетом, бронью или расходом");
                boolean checked=ManualSchedule.verifyHours(p,date,slot.startTime(),slot.endTime(),Boolean.TRUE.equals(update.allowUnverifiedHours()));
                p.setOpeningHoursChecked(checked);
                if(!checked) warnings.add("OPENING_HOURS_UNVERIFIED: "+p.getId());
                if(p.getStartTime()==null && p.getEndTime()==null) newlyScheduled.add(p.getId());
                p.setStartTime(slot.startTime());p.setEndTime(slot.endTime());
                p.setDurationMinutes((int)Duration.between(slot.startTime(),slot.endTime()).toMinutes());
                timeChanged=true;
            }
            if(fixed) ManualSchedule.validateTimes(p.getStartTime(),p.getEndTime());
            p.setFixedTime(fixed);
            changed=true;
        }
        if(changed) {
            if(timeChanged) {
                estimateMissingRoads(ordered,request,newlyScheduled,warnings);
                var agenda=ManualSchedule.validate(request,date,ordered);
                var old=DailyAgenda.read(trip.getDailyAgenda()).stream().filter(d->Objects.equals(d.dayId(),dayId)).findFirst().orElse(null);
                if(old!=null && ordered.stream().anyMatch(RoutePoint::hasTransportBooking)
                        && !old.schedule().blocks().equals(agenda.blocks()))
                    throw new ConflictException("Изменение перерывов затрагивает забронированный переезд");
                var oldWarnings=old==null?List.<String>of():old.schedule().warnings();
                if(agenda.warnings().stream().anyMatch(w->w.startsWith("MEAL_NOT_PLANNED") && !oldWarnings.contains(w)))
                    throw new ConflictException("Изменение не оставляет времени для приёма пищи");
                warnings.addAll(agenda.warnings());
                if(trip.getDailyPlanning()!=null) saveAgenda(trip,day,profile,agenda);
            }
            points.flush();
            touch(trip);
            budget.recalculate(tripId,false);
            tripRepository.flush();
        }
        return new Result(tripId,dayId,trip.getVersion(),ordered.stream().map(PointResponse::from).toList(),List.copyOf(warnings));
    }

    /** Только отсутствующая оценка на добавленном вручную месте, без подмены сохранённых дорог и цен. */
    private void estimateMissingRoads(List<RoutePoint> ordered,RouteGenerationRequest request,Set<Long> newlyScheduled,List<String> warnings) {
        var planner=new ServerRulesRouteBuilder();
        for(int i=1;i<ordered.size();i++) {
            var from=ordered.get(i-1);var to=ordered.get(i);
            if(!newlyScheduled.contains(to.getId()) || to.getTransportMode()!=null || to.getTransportMinutes()!=null || to.isManualTransport()
                    || to.hasTransportBooking() || to.isVisited() || from.isVisited()
                    || to.getTransportCost()!=null || budget.hasLinkedExpenses(to.getId(),BudgetArticleKind.TRANSPORT)) continue;
            if(from.getLatitude()==null || from.getLongitude()==null || to.getLatitude()==null || to.getLongitude()==null) continue;
            var t=planner.preferredTransport(planner.haversineKm(from.getLatitude(),from.getLongitude(),to.getLatitude(),to.getLongitude()),request.preferences());
            to.setTransportMode(TransportMode.valueOf(t.mode()));to.setTransportMinutes(t.minutes());
            to.setTransportNote("Оценка по расстоянию (ESTIMATE)");
            warnings.add("TRANSPORT_ESTIMATED: "+to.getId());
        }
    }

    @Transactional
    public RestResult rest(Long owner,Long tripId,RestUpdate update) {
        if(update==null || update.dates()==null) throw new BadRequestException("Укажи список dates");
        Trip trip=lock(owner,tripId,update.expectedRouteVersion());
        List<LocalDate> desired;
        try {
            desired=RestDays.normalize(update.dates());
            RestDays.validate(desired,trip.getStartDate(),trip.getEndDate());
        } catch(IllegalArgumentException ex) {throw new BadRequestException(ex.getMessage());}
        var old=trip.restDays();
        if(old.equals(desired)) return new RestResult(tripId,trip.getVersion(),old);
        var now=LocalDateTime.now(ZoneId.of(trip.getCityTimezone()));
        var affected=new TreeSet<LocalDate>(old);affected.addAll(desired);
        affected.removeIf(d->old.contains(d)==desired.contains(d));
        if(affected.stream().anyMatch(d->d.isBefore(now.toLocalDate())))
            throw new ConflictException("Нельзя менять прошедшие дни отдыха");
        var plans=days.findByTripIdOrderByDayNumber(tripId);
        var ledger=expenses.findByTripIdOrderByCreatedAtDesc(tripId);
        trip.setRestDays(desired);
        var profile=profiles.current();
        var request=DailyPlanningService.request(trip,profile);
        try {request.constraints().validateWindow(trip.getStartDate(),trip.getEndDate());}
        catch(IllegalArgumentException ex) {throw new ConflictException(ex.getMessage());}
        for(var date:affected) {
            var day=plans.stream().filter(d->d.getDate().equals(date)).findFirst().orElse(null);
            if(day==null) {
                if(plans.isEmpty() || !desired.contains(date)) continue; // настройка до генерации
                day=new DayPlan();day.setTripId(tripId);day.setDate(date);
                day.setDayNumber((int)ChronoUnit.DAYS.between(trip.getStartDate(),date)+1);
            }
            if(desired.contains(date)) {
                var existing=day.getId()==null?List.<RoutePoint>of():points.findByDayPlanIdOrderByOrderIndex(day.getId());
                var dayId=day.getId();
                if(!existing.isEmpty()) {
                    if(!Boolean.TRUE.equals(update.confirmClearDay()))
                        throw new ConflictException("Подтверди удаление незакреплённых посещений дня: "+date);
                    if(trip.hasLogisticsBookings() || existing.stream().anyMatch(p->PartialRoutePlanner.protectedVisit(p)
                            || ManualSchedule.isElapsed(p,date,now))
                            || ledger.stream().anyMatch(e->e.getDay()==null || Objects.equals(e.getDay().getId(),dayId)
                                || existing.stream().anyMatch(p->Objects.equals(p.getId(),e.getRoutePointId()))))
                        throw new ConflictException("В дне есть защищённые посещения, переезды или расходы: "+date);
                    points.deleteAll(existing);points.flush();
                }
                day.setTitle("День отдыха");day.setSummary("День отдыха без запланированных посещений");
            } else {
                day.setTitle("Свободный день");day.setSummary("День отдыха отменён. Добавь посещения вручную или перестрой маршрут.");
            }
            day=days.saveAndFlush(day);
            if(trip.getDailyPlanning()!=null) {
                var agenda=DailyAgenda.fromPoints(request,date,List.of());
                if(!agenda.feasible()) throw new ConflictException("Нет доступного окна дневного расписания: "+date);
                saveAgenda(trip,day,profile,agenda);
            }
        }
        touch(trip);
        budget.recalculate(tripId,false);
        tripRepository.flush();
        return new RestResult(tripId,trip.getVersion(),desired);
    }

    private void saveAgenda(Trip trip,DayPlan day,PlannerProfile profile,DailyAgenda.Schedule schedule) {
        var agendas=new ArrayList<>(DailyAgenda.read(trip.getDailyAgenda()));
        agendas.removeIf(a->Objects.equals(a.dayId(),day.getId()));
        agendas.add(new DailyAgenda.Day(day.getId(),day.getDate(),profile.version(),schedule));
        agendas.sort(Comparator.comparing(DailyAgenda.Day::date));
        trip.setDailyAgenda(DailyAgenda.write(agendas));
    }

    private Trip lock(Long owner,Long tripId,Long version) {
        Trip trip=trips.lockOwnedEditable(owner,tripId);
        CatalogPointService.checkVersion(trip,version);
        if(jobs.existsByTripIdAndStatusIn(tripId,List.of(AiJobStatus.PENDING,AiJobStatus.RUNNING)))
            throw new ConflictException("Дождись завершения генерации");
        return trip;
    }

    private void touch(Trip trip) {trip.touchRoute();tripRepository.saveAndFlush(trip);}
}
