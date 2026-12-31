package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.shturmanai.ai.OpeningWindowSnapshot;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.*;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;

import java.time.*;
import java.util.*;

/** Owner-approved refresh. Reading a proposal is local-only; only explicit POST performs provider lookups. */
@Service
public class OpeningHoursRefreshService {
    public static final int MAX_POINTS=6;
    public static final int TTL_HOURS=OpeningWindowSnapshot.FRESH_HOURS;
    private final TripService trips;
    private final TripRepository tripRepository;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final AiGenerationJobRepository jobs;
    private final PlaceSearchService places;
    private final TransactionTemplate tx;

    public OpeningHoursRefreshService(TripService trips,TripRepository tripRepository,DayPlanRepository days,
                                      RoutePointRepository points,AiGenerationJobRepository jobs,PlaceSearchService places,
                                      PlatformTransactionManager transactions) {
        this.trips=trips;this.tripRepository=tripRepository;this.days=days;this.points=points;
        this.jobs=jobs;this.places=places;this.tx=new TransactionTemplate(transactions);
    }
    public record Item(Long pointId,String name,LocalDate date,Instant checkedAt,String status) {}
    public record Proposal(Long routeVersion,List<Item> points,int maxPoints) {}
    public record Request(Long expectedRouteVersion,List<Long> pointIds,Boolean confirm) {}
    public record Outcome(Long pointId,String status,Instant checkedAt) {}
    public record Result(Long routeVersion,List<Outcome> points) {}
    private record Target(RoutePoint point,LocalDate date) {}
    private record Fetched(CatalogPlace place,String error) {}

    public Proposal proposal(Long user,Long tripId) {
        Trip trip=trips.getOwnedEditable(user,tripId);
        if(jobs.existsByTripIdAndStatusIn(tripId,List.of(AiJobStatus.PENDING,AiJobStatus.RUNNING)))
            return new Proposal(trip.getVersion(),List.of(),MAX_POINTS);
        return new Proposal(trip.getVersion(),eligible(trip).values().stream().map(t->new Item(
                t.point().getId(),t.point().getName(),t.date(),stamp(t.point()),status(t.point(),t.date(),utcNow()))).toList(),MAX_POINTS);
    }
    public Result refresh(Long user,Long tripId,Request request) {
        if(request==null || !Boolean.TRUE.equals(request.confirm()) || request.expectedRouteVersion()==null
                || request.pointIds()==null || request.pointIds().isEmpty() || request.pointIds().size()>MAX_POINTS
                || request.pointIds().stream().anyMatch(id->id==null || id<=0)
                || new HashSet<>(request.pointIds()).size()!=request.pointIds().size())
            throw new BadRequestException("Подтверди обновление от 1 до 6 уникальных посещений и версию маршрута");
        Trip trip=trips.getOwnedEditable(user,tripId);
        CatalogPointService.checkVersion(trip,request.expectedRouteVersion());
        requireIdle(tripId);
        Map<Long,Target> targets=eligible(trip);
        if(!targets.keySet().containsAll(request.pointIds())) throw new ConflictException("Посещения не требуют обновления или недоступны");
        Map<String,Fetched> fetched=new LinkedHashMap<>();
        boolean stopped=false;
        for(Long id:request.pointIds()) {
            var target=targets.get(id);String key=target.point().getDgisId();
            if(fetched.containsKey(key)) continue;
            if(stopped){fetched.put(key,new Fetched(null,"DATA_STALE: LIMIT"));continue;}
            Trip latest=trips.getOwnedEditable(user,tripId);
            CatalogPointService.checkVersion(latest,request.expectedRouteVersion());
            requireIdle(tripId);
            try {fetched.put(key,new Fetched(places.verifiedPlace(user,latest,key),null));}
            catch(ProviderBudgetException|AccountAccessException|TooManyRequestsException e) {
                stopped=true;fetched.put(key,new Fetched(null,"DATA_STALE: LIMIT"));
            } catch(NotFoundException e) {fetched.put(key,new Fetched(null,"DATA_STALE: CATALOG_NOT_FOUND"));}
            catch(BadRequestException e) {fetched.put(key,new Fetched(null,"DATA_STALE: CATALOG_CHANGED"));}
            catch(ExternalServiceException e) {fetched.put(key,new Fetched(null,"DATA_STALE"));}
        }
        // No provider calls under database write locks.
        return tx.execute(ignored->{
            Trip locked=trips.lockOwnedEditable(user,tripId);
            CatalogPointService.checkVersion(locked,request.expectedRouteVersion());
            requireIdle(tripId);
            var current=eligible(locked);
            if(!current.keySet().containsAll(request.pointIds())) throw new RouteChangedException("ROUTE_CHANGED: посещения изменились");
            var result=new ArrayList<Outcome>();boolean changed=false;
            for(Long id:request.pointIds()){
                Target t=current.get(id);RoutePoint p=t.point();var f=fetched.get(p.getDgisId());
                if(f==null || f.error()!=null || f.place()==null){
                    result.add(new Outcome(id,f==null?"DATA_STALE":f.error(),stamp(p)));continue;
                }
                var place=f.place();
                if(!Objects.equals(p.getDgisId(),place.externalId()) || !same(p.getLatitude(),place.latitude())
                        || !same(p.getLongitude(),place.longitude())){
                    result.add(new Outcome(id,"DATA_STALE: CATALOG_CHANGED",stamp(p)));continue;
                }
                String snapshot=OpeningWindowSnapshot.capture(place.openingHours(),t.date());
                // Unknown result is not fresh confirmed opening data.
                if(snapshot==null){result.add(new Outcome(id,"DATA_STALE: OPENING_HOURS_UNKNOWN",stamp(p)));continue;}
                p.setOpeningWindows(snapshot);p.setOpeningHoursVerifiedAt(utcNow());p.setOpeningHoursChecked(true);
                changed=true;result.add(new Outcome(id,status(p,t.date(),utcNow()),stamp(p)));
                // No changes to visit times, prices, bookings or catalogue identity.
            }
            if(changed){locked.touchRoute();points.flush();tripRepository.flush();}
            return new Result(locked.getVersion(),List.copyOf(result));
        });
    }
    private Map<Long,Target> eligible(Trip trip){
        var local=LocalDateTime.now(ZoneId.of(trip.getCityTimezone()));
        var utc=utcNow();
        if(trip.getStartDate().atStartOfDay().isAfter(local.plusHours(48)) || trip.getEndDate().isBefore(local.toLocalDate()))
            return Map.of();
        var dates=new HashMap<Long,LocalDate>();
        for(var day:days.findByTripIdOrderByDayNumber(trip.getId()))
            if(!day.getDate().isBefore(local.toLocalDate())&&!trip.isRestDay(day.getDate())) dates.put(day.getId(),day.getDate());
        Map<Long,Target> result=new LinkedHashMap<>();
        for(var point:points.findByDayPlanTripIdOrderByOrder(trip.getId())){
            LocalDate date=dates.get(point.getDayPlanId());
            if(date==null || point.isVisited() || point.getDgisId()==null || point.getCatalogVerifiedAt()==null
                    || point.getStartTime()==null || point.getEndTime()==null
                    || date.atTime(point.getEndTime()).isBefore(local)) continue;
            if(point.getOpeningHoursVerifiedAt()==null || !point.getOpeningHoursVerifiedAt().plusHours(TTL_HOURS).isAfter(utc))
                result.put(point.getId(),new Target(point,date));
        }
        return result;
    }
    private void requireIdle(Long tripId){
        if(jobs.existsByTripIdAndStatusIn(tripId,List.of(AiJobStatus.PENDING,AiJobStatus.RUNNING)))
            throw new ConflictException("GENERATION_IN_PROGRESS: дождись завершения генерации");
    }
    private static boolean same(java.math.BigDecimal a,java.math.BigDecimal b){return a!=null && b!=null && a.compareTo(b)==0;}
    private static Instant stamp(RoutePoint p){return p.getOpeningHoursVerifiedAt()==null?null:p.getOpeningHoursVerifiedAt().toInstant(ZoneOffset.UTC);}
    private static LocalDateTime utcNow(){return LocalDateTime.now(ZoneOffset.UTC);}
    public static String status(RoutePoint p,LocalDate date,LocalDateTime now){
        try {
            var window=OpeningWindowSnapshot.read(p.openingWindows(),date);
            if(window==null || p.getOpeningHoursVerifiedAt()==null || p.getStartTime()==null || p.getEndTime()==null)
                return "OPENING_HOURS_UNKNOWN";
            if(!p.getOpeningHoursVerifiedAt().plusHours(TTL_HOURS).isAfter(now)) return "DATA_STALE";
            return window.fits(p.getStartTime(),p.getEndTime())?"VERIFIED":"WORKING_HOURS_MISMATCH";
        } catch(RuntimeException e){return "OPENING_HOURS_UNKNOWN";}
    }
}
