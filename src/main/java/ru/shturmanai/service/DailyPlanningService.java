package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.*;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.*;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

@Service
public class DailyPlanningService {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final TripService trips;
    private final TripRepository tripRepository;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final AiGenerationJobRepository jobs;
    private final PlannerProfileService profiles;
    private final BudgetRecalculator budget;

    public DailyPlanningService(TripService trips,TripRepository tripRepository,DayPlanRepository days,
            RoutePointRepository points,AiGenerationJobRepository jobs,PlannerProfileService profiles,BudgetRecalculator budget) {
        this.trips=trips;this.tripRepository=tripRepository;this.days=days;this.points=points;
        this.jobs=jobs;this.profiles=profiles;this.budget=budget;
    }
    public record Update(Long expectedRouteVersion,DailyPlanningSettings settings) {}
    public record Result(Long tripId,Long routeVersion,DailyPlanningSettings settings,List<DailyAgenda.Day> days,DailyPlanningSettings defaults) {}
    public record PublicBlock(DailyAgenda.Kind kind,DailyPlanningSettings.MealKind meal,java.time.LocalTime start,java.time.LocalTime end,Integer pointOrder) {}
    public record PublicDay(Long dayId,java.time.LocalDate date,List<PublicBlock> blocks) {}

    @Transactional(readOnly=true)
    public Result get(Long owner,Long tripId) {return result(trips.requireOwner(owner,tripId));}

    @Transactional(readOnly=true)
    public List<PublicDay> agenda(Long actor,Long tripId) {
        var trip=trips.getOwned(actor,tripId);
        return DailyAgenda.read(trip.getDailyAgenda()).stream().map(d->new PublicDay(d.dayId(),d.date(),
                d.schedule().blocks().stream().map(b->new PublicBlock(b.kind(),b.meal(),b.start(),b.end(),b.pointOrder())).toList())).toList();
    }

    @Transactional
    public Result save(Long owner,Long tripId,Update update) {
        if(update==null || update.expectedRouteVersion()==null) throw new BadRequestException("Укажи expectedRouteVersion");
        Trip trip=trips.lockOwnedEditable(owner,tripId);
        CatalogPointService.checkVersion(trip,update.expectedRouteVersion());
        if(jobs.existsByTripIdAndStatusIn(tripId,List.of(AiJobStatus.PENDING,AiJobStatus.RUNNING)))
            throw new ConflictException("Дождись завершения генерации");
        var settings=update.settings();
        if (days.hasTransportBookings(tripId) && !Objects.equals(settings, DailyPlanningSettings.read(trip.getDailyPlanning())))
            throw new ConflictException("Перерывы могут изменить время забронированного переезда. Сначала пересмотри бронь");
        if(settings!=null) {
            try {settings.validateChildren(trip.getChildrenCount());}
            catch(IllegalArgumentException ex) {throw new BadRequestException(ex.getMessage());}
        }
        trip.setDailyPlanning(settings==null?null:settings.toJson());
        var profile=profiles.current();
        var request=request(trip,profile);
        List<DailyAgenda.Day> agendas=new ArrayList<>();
        if(settings!=null) {
            try {request.constraints().validateWindow(trip.getStartDate(),trip.getEndDate());}
            catch(IllegalArgumentException ex) {throw new BadRequestException(ex.getMessage());}
            for(var day:days.findByTripIdOrderByDayNumber(tripId)) {
                var schedule=DailyAgenda.fromPoints(request,day.getDate(),points.findByDayPlanIdOrderByOrderIndex(day.getId()));
                if(!schedule.feasible()) throw new ConflictException("Семейные ограничения не помещаются в маршрут. Передай новые dailyPlanning при полной генерации");
                agendas.add(new DailyAgenda.Day(day.getId(),day.getDate(),profile.version(),schedule));
            }
        }
        trip.setDailyAgenda(settings==null?null:DailyAgenda.write(agendas));
        trip.touchRoute();
        tripRepository.saveAndFlush(trip);
        budget.recalculate(tripId,false);
        tripRepository.flush();
        return result(trip);
    }

    static RouteGenerationRequest request(Trip trip,PlannerProfile profile) {
        var pace=trip.getPace()==null?Pace.MODERATE:trip.getPace();
        return new RouteGenerationRequest(trip.getId(),trip.getCity(),trip.getCityLatitude(),trip.getCityLongitude(),
                trip.getCityTimezone(),trip.getStartDate(),trip.getEndDate(),trip.getBudget(),trip.getPeopleCount(),
                trip.getAdultsCount(),trip.getChildrenCount(),trip.getCurrency(),trip.getInterests(),
                new RoutePreferences(pace,trip.getChildrenCount()>0,trip.getMaxDailyWalkingKm(),trip.getTransportPreference(),
                        PacePolicy.of(pace,trip.getPaceSettings(),JSON)),true,null,
                new PlanningConstraints(trip.getArrivalTime(),trip.getDepartureTime(),List.of(),false,
                        TripLogistics.read(trip.getLogistics()),DailyPlanningSettings.read(trip.getDailyPlanning()),trip.restDays()))
                .withPlannerProfile(profile);
    }
    /** Не сдвигать уже сохранённые интервалы питания и отдыха при точечной замене. */
    static void requireUnchanged(Trip trip,DayPlan day,List<RoutePoint> points,RouteGenerationRequest request) {
        if(trip.getDailyPlanning()==null) return;
        var old=DailyAgenda.read(trip.getDailyAgenda()).stream().filter(d->Objects.equals(d.dayId(),day.getId())).findFirst()
                .orElseThrow(()->new ConflictException("Расписание перерывов отсутствует"));
        var actual=DailyAgenda.fromPoints(request,day.getDate(),points);
        if(!actual.feasible() || !old.schedule().blocks().equals(actual.blocks()))
            throw new ConflictException("Изменение нарушит сохранённые интервалы питания или отдыха");
    }
    private static Result result(Trip trip) {
        return new Result(trip.getId(),trip.getVersion(),DailyPlanningSettings.read(trip.getDailyPlanning()),DailyAgenda.read(trip.getDailyAgenda()),DailyPlanningSettings.defaults(trip.getChildrenCount()));
    }
}
