package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.*;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.repository.*;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** Приватные параметры хранятся отдельно от публичного представления маршрута. */
@Service
public class TripLogisticsService {
    private final TripService trips;
    private final TripRepository tripRepository;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final AiGenerationJobRepository jobs;
    private final PlannerProfileService profiles;
    private final JsonMapper json;
    private final BudgetRecalculator budgets;

    public TripLogisticsService(TripService trips, TripRepository tripRepository, DayPlanRepository days,
                                RoutePointRepository points, AiGenerationJobRepository jobs,
                                PlannerProfileService profiles, JsonMapper json, BudgetRecalculator budgets) {
        this.trips=trips; this.tripRepository=tripRepository; this.days=days; this.points=points;
        this.jobs=jobs; this.profiles=profiles; this.json=json; this.budgets=budgets;
    }

    /** null logistics сбрасывает конфигурацию; времена заданы явно и не наследуются. */
    public record Update(Long expectedRouteVersion, LocalTime arrivalTime, LocalTime departureTime, TripLogistics logistics) {}
    public record Leg(String mode,int estimatedMinutes,LocalTime start,LocalTime end,String priceQuality) {}
    public record DayBoundary(LocalDate date, LocalTime windowStart, LocalTime windowEnd,
                              TripLogistics.Position origin, TripLogistics.Position destination,
                              Leg arrivalLeg, Leg departureLeg, boolean scheduleFits, List<String> warnings) {}
    public record Result(Long tripId,Long routeVersion,LocalTime arrivalTime,LocalTime departureTime,
                         TripLogistics logistics,List<DayBoundary> days) {}

    @Transactional(readOnly=true)
    public Result get(Long owner,Long tripId) {
        return result(trips.requireOwner(owner,tripId));
    }

    @Transactional
    public Result save(Long owner,Long tripId,Update update) {
        if (update==null || update.expectedRouteVersion()==null) throw new BadRequestException("Укажи expectedRouteVersion");
        Trip trip=trips.lockOwnedEditable(owner,tripId);
        CatalogPointService.checkVersion(trip,update.expectedRouteVersion());
        if ((trip.hasLogisticsBookings() || days.hasPointBookings(tripId) || days.hasFixedTimes(tripId))
                && !ru.shturmanai.entity.LogisticsBookings.sameSchedule(trip, update.arrivalTime(), update.departureTime(), update.logistics()))
            throw new ConflictException("Логистика связана с бронями или фиксированным временем. Сначала пересмотри защиту");
        if(trip.getDailyPlanning()!=null && days.existsByTripId(tripId))
            throw new ConflictException("Сначала сбрось или перестрой дневные интервалы");
        if (jobs.existsByTripIdAndStatusIn(tripId,List.of(AiJobStatus.PENDING,AiJobStatus.RUNNING)))
            throw new ConflictException("Дождись завершения генерации");
        var constraints=new PlanningConstraints(update.arrivalTime(),update.departureTime(),List.of(),false,update.logistics());
        try { constraints.validateWindow(trip.getStartDate(),trip.getEndDate()); }
        catch (IllegalArgumentException e) { throw new BadRequestException(e.getMessage()); }
        trip.setLogistics(update.logistics()==null?null:update.logistics().toJson());
        trip.setArrivalTime(update.arrivalTime());
        trip.setDepartureTime(update.departureTime());
        if (update.logistics()==null) {
            for (var day:days.findByTripIdOrderByDayNumber(tripId)) {
                if (points.findByDayPlanIdOrderByOrderIndex(day.getId()).stream().anyMatch(p ->
                        (p.getStartTime()!=null && p.getStartTime().toSecondOfDay()<60*constraints.start(day.getDate(),trip.getStartDate()))
                        || (p.getEndTime()!=null && p.getEndTime().toSecondOfDay()>60*constraints.end(day.getDate(),trip.getEndDate()))))
                    throw new ConflictException("Новое окно не покрывает существующие посещения");
            }
        }
        if (update.logistics()!=null && bounds(trip,update.logistics()).stream().anyMatch(d -> !d.scheduleFits()))
            throw new ConflictException("Новые параметры не помещаются в существующий маршрут");
        trip.touchRoute();
        tripRepository.saveAndFlush(trip);
        budgets.recalculate(tripId,false);
        tripRepository.flush();
        return result(trip);
    }

    private Result result(Trip trip) {
        TripLogistics configuration=TripLogistics.read(trip.getLogistics());
        return new Result(trip.getId(),trip.getVersion(),trip.getArrivalTime(),trip.getDepartureTime(),
                configuration,bounds(trip,configuration));
    }

    private List<DayBoundary> bounds(Trip trip,TripLogistics logistics) {
        var existing=days.findByTripIdOrderByDayNumber(trip.getId());
        var constraints=new PlanningConstraints(trip.getArrivalTime(),trip.getDepartureTime(),List.of(),false,logistics);
        var pace=profiles.current().policy(trip.getPace(),PacePolicy.of(trip.getPace(),trip.getPaceSettings(),json));
        var prefs=new RoutePreferences(trip.getPace(),trip.getChildrenCount()>0,trip.getMaxDailyWalkingKm(),trip.getTransportPreference(),pace);
        var result=new ArrayList<DayBoundary>();
        for (LocalDate day=trip.getStartDate(); !day.isAfter(trip.getEndDate()); day=day.plusDays(1)) {
            LocalDate date=day;
            var plan=existing.stream().filter(d->d.getDate().equals(date)).findFirst().orElse(null);
            var visits=plan==null?List.<RoutePoint>of():points.findByDayPlanIdOrderByOrderIndex(plan.getId());
            var origin=logistics==null?null:logistics.origin(date,trip.getStartDate());
            var destination=logistics==null?null:logistics.destination(date,trip.getEndDate());
            int start=constraints.start(date,trip.getStartDate()),end=constraints.end(date,trip.getEndDate());
            List<String> warnings=new ArrayList<>();
            if (logistics==null) warnings.add("LEGACY_ORIGIN_ESTIMATE");
            else {
                if (origin==null) warnings.add("ORIGIN_NOT_SET");
                if (destination==null) warnings.add("DESTINATION_NOT_SET");
                if (origin!=null || destination!=null) warnings.add("BOUNDARY_COST_UNKNOWN");
            }
            boolean fits=start<end;
            Leg incoming=null,outgoing=null;
            if (!visits.isEmpty()) {
                if (visits.stream().anyMatch(p -> p.getLatitude()==null || p.getLongitude()==null ||
                        p.getStartTime()==null || p.getEndTime()==null || !p.getEndTime().isAfter(p.getStartTime()))) {
                    fits=false;
                    warnings.add("UNSCHEDULED_VISITS");
                } else {
                    var first=visits.getFirst(); var last=visits.getLast();
                    var actualOrigin=constraints.origin(date,trip.getStartDate(),trip.getCityLatitude(),trip.getCityLongitude());
                    var entry=BoundaryLegs.estimate(actualOrigin,first.getLatitude(),first.getLongitude(),prefs);
                    var exit=BoundaryLegs.estimate(destination,last.getLatitude(),last.getLongitude(),prefs);
                    fits &= BoundaryLegs.fits(entry,first.getStartTime().toSecondOfDay()/60-start,pace,prefs,0);
                    double walking=entry.walkingKm();
                    var planner=new ServerRulesRouteBuilder();
                    for (int i=1;i<visits.size();i++) {
                        var prev=visits.get(i-1); var current=visits.get(i);
                        if (current.getTransportMinutes()==null || current.getTransportMode()==null)
                            fits=false;
                        else {
                            fits &= current.getTransportMinutes()<=pace.maxTransferMinutes()
                                    && java.time.Duration.between(prev.getEndTime(),current.getStartTime()).toMinutes()
                                        >=current.getTransportMinutes()+pace.bufferMinutes();
                            if (current.getTransportMode()==TransportMode.WALK)
                                walking+=planner.haversineKm(prev.getLatitude(),prev.getLongitude(),current.getLatitude(),current.getLongitude())*1.3;
                        }
                    }
                    fits &= BoundaryLegs.fits(exit,end-last.getEndTime().toSecondOfDay()/60,pace,prefs,walking);
                    var blocks=DailyAgenda.read(trip.getDailyAgenda()).stream().filter(d->d.date().equals(date))
                            .findFirst().map(d->d.schedule().blocks()).orElse(List.of());
                    var incomingEnd=blocks.stream().filter(b->b.kind()==DailyAgenda.Kind.REST && b.end().equals(first.getStartTime()))
                            .map(DailyAgenda.Block::start).findFirst().orElse(first.getStartTime());
                    var outgoingStart=blocks.stream().filter(b->b.kind()==DailyAgenda.Kind.REST && b.start().equals(last.getEndTime()))
                            .map(DailyAgenda.Block::end).findFirst().orElse(last.getEndTime());
                    if (origin!=null && incomingEnd.toSecondOfDay()/60-entry.minutes()>=0)
                        incoming=new Leg(entry.mode(),entry.minutes(),incomingEnd.minusMinutes(entry.minutes()),incomingEnd,"UNKNOWN");
                    if (destination!=null && outgoingStart.toSecondOfDay()/60+exit.minutes()<1440)
                        outgoing=new Leg(exit.mode(),exit.minutes(),outgoingStart,outgoingStart.plusMinutes(exit.minutes()),"UNKNOWN");
                }
            } else if (origin!=null || destination!=null) warnings.add("NO_VISITS_FOR_BOUNDARY_LEGS");
            if (!fits) warnings.add("BOUNDARY_WINDOW_CONFLICT");
            // Invalid windows must remain visible, never wrap a negative reserve-adjusted time into another day.
            result.add(new DayBoundary(day,asTime(start),asTime(end),origin,destination,incoming,outgoing,fits,List.copyOf(warnings)));
        }
        return List.copyOf(result);
    }

    private static LocalTime asTime(int minute) {
        return minute<0 || minute>=1440?null:LocalTime.ofSecondOfDay(minute*60L);
    }
}
