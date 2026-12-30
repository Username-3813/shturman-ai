package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.PacePolicy;
import ru.shturmanai.ai.PlanningConstraints;
import ru.shturmanai.ai.TripLogistics;
import ru.shturmanai.ai.BoundaryLegs;
import ru.shturmanai.ai.RoutePreferences;
import ru.shturmanai.ai.ServerRulesRouteBuilder;
import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.dto.request.ReplacePointRequest;
import ru.shturmanai.dto.request.AddPlaceRequest;
import ru.shturmanai.dto.request.UpdatePointFlagsRequest;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.TripRepository;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.ai.CatalogCandidates;
import ru.shturmanai.ai.DailyAgenda;
import ru.shturmanai.ai.ManualPlaceInsertion;
import ru.shturmanai.ai.OpeningWindowSnapshot;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import ru.shturmanai.repository.RoutePointRepository;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/** Только локальные транзакции. Каталог передаётся серверным вызывающим сервисом. */
@Service
public class CatalogPointWriter {
    private final TripService trips;
    private final RoutePointRepository points;
    private final DayPlanRepository days;
    private final ServerRulesRouteBuilder planner;
    private final BudgetRecalculator budget;
    private final JsonMapper json;
    private final PlannerProfileService profiles;
    private final AiGenerationJobRepository jobs;
    private final TripRepository tripRepository;

    public CatalogPointWriter(TripService trips, RoutePointRepository points, DayPlanRepository days,
                              ServerRulesRouteBuilder planner, BudgetRecalculator budget, JsonMapper json,
                              PlannerProfileService profiles, AiGenerationJobRepository jobs, TripRepository tripRepository) {
        this.trips = trips; this.points = points; this.days = days; this.planner = planner; this.budget = budget; this.json = json; this.profiles=profiles; this.jobs=jobs; this.tripRepository=tripRepository;
    }

    public record InsertResponse(Long tripId, Long dayId, Long routeVersion, PointResponse point,
                                 List<PointResponse> points, List<String> warnings) {}

    /** До внешнего запроса и после захвата блокировки; никакой платной операции внутри записи. */
    void checkInsert(Trip trip, DayPlan day, Long owner, AddPlaceRequest request) {
        if(request==null || request.externalId()==null || !request.externalId().matches("[A-Za-z0-9_:@.-]{1,128}"))
            throw new BadRequestException("Для посещения требуется подтверждённый ID 2ГИС");
        CatalogPointService.checkVersion(trip,request.expectedRouteVersion());
        if(jobs.existsByTripIdAndStatusIn(trip.getId(),List.of(AiJobStatus.PENDING,AiJobStatus.RUNNING)))
            throw new ConflictException("Дождись завершения генерации");
        var profile=profiles.current();
        var planning=DailyPlanningService.request(trip,profile);
        var now=LocalDateTime.now(ZoneId.of(trip.getCityTimezone()));
        ManualPlaceInsertion.validateDate(planning,day.getDate(),request.startTime(),request.endTime(),now,trip.hasLogisticsBookings());
        if(points.findByDayPlanTripIdOrderByOrder(trip.getId()).stream().anyMatch(p->request.externalId().equals(p.getDgisId())))
            throw new ConflictException("Это место уже есть в маршруте");
        if(!Boolean.TRUE.equals(request.allowRevisit()) && !points.findVisitedIds(owner,List.of(request.externalId())).isEmpty())
            throw new ConflictException("Место уже посещено. Для повторного посещения требуется подтверждение");
        var ordered=points.findByDayPlanIdOrderByOrderIndex(day.getId());
        int index=ManualPlaceInsertion.insertionIndex(planning,ordered,request.startTime(),request.endTime());
        if(index<ordered.size()) {
            var next=ordered.get(index);
            ManualPlaceInsertion.validateSuccessor(next,day.getDate(),now,budget.hasLinkedExpenses(next.getId(),BudgetArticleKind.TRANSPORT));
        }
    }

    @Transactional
    public InsertResponse addToDay(Long userId, Long tripId, Long dayId, AddPlaceRequest request, CatalogPlace verified) {
        Trip trip=trips.lockOwnedEditable(userId,tripId);
        DayPlan day=days.findByIdAndTripId(dayId,tripId).orElseThrow(()->new NotFoundException("День не найден"));
        checkInsert(trip,day,userId,request);
        verified=CatalogCandidates.normalize(verified);
        if(verified==null || !request.externalId().equals(verified.externalId()))
            throw new BadRequestException("Место не подтверждено каталогом");

        var profile=profiles.current();
        var planning=DailyPlanningService.request(trip,profile);
        var ordered=points.findByDayPlanIdOrderByOrderIndex(dayId);
        var protectedRoads=new HashSet<Long>();
        for(var p:ordered) if(budget.hasLinkedExpenses(p.getId(),BudgetArticleKind.TRANSPORT)) protectedRoads.add(p.getId());
        var point=new RoutePoint();
        point.setDayPlanId(dayId);
        point.setSource(PointSource.EXTERNAL);
        point.setName(verified.name());
        point.setAddress(verified.address());
        point.setLatitude(verified.latitude());
        point.setLongitude(verified.longitude());
        point.setType(PointType.valueOf(planner.typeOf(verified)));
        point.setExposure(ru.shturmanai.ai.PlaceExposureClassifier.classify(verified));
        point.setDgisId(verified.externalId());
        point.setCatalogVerifiedAt(LocalDateTime.now(ZoneOffset.UTC));
        point.setOpeningWindows(OpeningWindowSnapshot.capture(verified.openingHours(),day.getDate()));
        point.setStartTime(request.startTime());
        point.setEndTime(request.endTime());
        point.setDurationMinutes((int)Duration.between(request.startTime(),request.endTime()).toMinutes());
        point.setDescription("Выбрано пользователем из каталога 2ГИС");
        point.setFixedTime(true);
        point.setCurrency(trip.getCurrency());
        var agendas=new ArrayList<>(DailyAgenda.read(trip.getDailyAgenda()));
        var oldAgenda=agendas.stream().filter(a->Objects.equals(a.dayId(),dayId)).findFirst().orElse(null);
        var plan=ManualPlaceInsertion.plan(planning,day.getDate(),ordered,point,protectedRoads,
                trip.hasLogisticsBookings(),oldAgenda==null?null:oldAgenda.schedule(),
                LocalDateTime.now(ZoneId.of(trip.getCityTimezone())),Boolean.TRUE.equals(request.allowUnverifiedHours()));

        // Полная проверка прошла: существующие посещения не перемещаются и не теряют цены или брони.
        point.setOpeningHoursChecked(plan.openingHoursChecked());
        ManualPlaceInsertion.road(point,plan.incoming());
        point.setOrderIndex(plan.index()+1);
        for(int i=0;i<ordered.size();i++) ordered.get(i).setOrderIndex(i<plan.index()?i+1:i+2);
        if(plan.outgoing()!=null) ManualPlaceInsertion.road(ordered.get(plan.index()),plan.outgoing());
        var saved=points.save(point);
        if(ordered.isEmpty()) day.setTitle("День "+day.getDayNumber());
        day.setSummary("Добавлено посещение из каталога 2ГИС");
        if(trip.getDailyPlanning()!=null) {
            agendas.removeIf(a->Objects.equals(a.dayId(),dayId));
            agendas.add(new DailyAgenda.Day(dayId,day.getDate(),profile.version(),plan.agenda()));
            agendas.sort(Comparator.comparing(DailyAgenda.Day::date));
            trip.setDailyAgenda(DailyAgenda.write(agendas));
        }
        trip.touchRoute();
        points.flush();
        budget.recalculate(tripId,false);
        tripRepository.flush();
        var updated=new ArrayList<>(ordered);
        updated.add(plan.index(),saved);
        return new InsertResponse(tripId,dayId,trip.getVersion(),PointResponse.from(saved),
                updated.stream().map(PointResponse::from).toList(),plan.warnings());
    }

    @Transactional
    public PointResponse updateFlags(Long userId, Long tripId, Long pointId, UpdatePointFlagsRequest request) {
        Trip trip = trips.lockOwnedEditable(userId, tripId);
        CatalogPointService.checkVersion(trip, request.expectedRouteVersion());
        RoutePoint point = point(tripId, pointId);
        if (request.requiredPlace() == null && request.visited() == null && request.pinned() == null && request.exposure() == null)
            throw new BadRequestException("Укажи requiredPlace, visited, pinned или exposure");
        if ((request.requiredPlace() != null || request.visited() != null)
                && (point.getDgisId() == null || point.getCatalogVerifiedAt() == null))
            throw new BadRequestException("Сначала требуется подтверждённый объект 2ГИС");
        if (request.requiredPlace() != null) point.setRequiredPlace(request.requiredPlace());
        if (request.visited() != null) point.setVisited(request.visited());
        if (Boolean.FALSE.equals(request.pinned()) && (budget.hasLinkedExpenses(pointId, BudgetArticleKind.VISIT)
                || budget.hasLinkedExpenses(pointId, BudgetArticleKind.TRANSPORT)))
            throw new ConflictException("К точке привязан расход. Сначала исправь связь расхода");
        if (request.pinned() != null) point.setPinned(request.pinned());
        if (request.exposure() != null) point.setExposure(request.exposure());
        trip.touchRoute();
        return PointResponse.from(points.saveAndFlush(point));
    }

    @Transactional
    public PointResponse replace(Long userId, Long tripId, Long pointId, ReplacePointRequest request, CatalogPlace catalog) {
        Trip trip = trips.lockOwnedEditable(userId, tripId);
        CatalogPointService.checkVersion(trip, request.expectedRouteVersion());
        RoutePoint old = point(tripId, pointId);
        CatalogPointService.checkReplaceable(old);
        if (catalog == null || !Objects.equals(catalog.externalId(), request.externalId())
                || Objects.equals(old.getDgisId(), catalog.externalId())) throw new BadRequestException("Некорректный новый объект");
        if (points.findByDayPlanTripIdOrderByOrder(tripId).stream()
                .anyMatch(p -> catalog.externalId().equals(p.getDgisId())))
            throw new ConflictException("Это место уже есть в маршруте");
        if (!Boolean.TRUE.equals(request.allowRevisit())
                && !points.findVisitedIds(userId, List.of(catalog.externalId())).isEmpty())
            throw new ConflictException("Место уже посещено. Для повторного посещения требуется подтверждение");

        DayPlan day = days.findByIdAndTripId(old.getDayPlanId(), tripId)
                .orElseThrow(() -> new NotFoundException("День не найден"));
        List<RoutePoint> ordered = points.findByDayPlanIdOrderByOrderIndex(day.getId());
        int index = -1;
        for (int i = 0; i < ordered.size(); i++) if (Objects.equals(ordered.get(i).getId(), pointId)) index = i;
        if (index < 0) throw new NotFoundException("Точка не найдена");
        if (ordered.stream().anyMatch(p -> p.getStartTime() == null || p.getEndTime() == null
                || p.getLatitude() == null || p.getLongitude() == null))
            throw new ConflictException("День содержит точки без расписания или координат");
        if (index + 1 < ordered.size() && (ordered.get(index + 1).hasTransportBooking() || ordered.get(index + 1).isVisited() || ordered.get(index + 1).isManualTransport()
                || ordered.get(index + 1).getTransportCost() != null))
            throw new ConflictException("Замена затрагивает защищённую дорогу к соседней точке");

        PacePolicy policy = profiles.current().policy(trip.getPace(),PacePolicy.of(trip.getPace(),trip.getPaceSettings(),json));
        RoutePreferences prefs = new RoutePreferences(trip.getPace(), trip.getChildrenCount() > 0,
                trip.getMaxDailyWalkingKm(), trip.getTransportPreference(), policy);
        if (ordered.size() > policy.maxPointsPerDay()) throw new ConflictException("Превышен лимит точек в дне");
        var window = new PlanningConstraints(trip.getArrivalTime(), trip.getDepartureTime(), List.of(), false, TripLogistics.read(trip.getLogistics()));
        int startLimit = window.start(day.getDate(), trip.getStartDate());
        int endLimit = window.end(day.getDate(), trip.getEndDate());
        if (startLimit >= endLimit) throw new ConflictException("Нет доступного окна планирования в этот день");
        var dailyRequest=DailyPlanningService.request(trip,profiles.current());
        int duration = ru.shturmanai.ai.DailyAgenda.visitDuration(dailyRequest,planner.typeOf(catalog),planner.durationOf(catalog));
        int startMinute = old.getStartTime().toSecondOfDay() / 60;
        int newEndMinute = startMinute + duration;
        if (newEndMinute > old.getEndTime().toSecondOfDay() / 60 || newEndMinute > endLimit
                || CatalogOpeningHours.earliest(catalog.openingHours(), day.getDate(), startMinute, duration, newEndMinute) != startMinute)
            throw new ConflictException("Новое место не помещается в прежний интервал посещения");
        LocalTime newEnd = LocalTime.ofSecondOfDay(newEndMinute * 60L);

        ServerRulesRouteBuilder.TransportEstimate incoming = null, outgoing = null;
        var origin=window.origin(day.getDate(),trip.getStartDate(),trip.getCityLatitude(),trip.getCityLongitude());
        BigDecimal previousLat = origin==null?trip.getCityLatitude():origin.latitude();
        BigDecimal previousLon = origin==null?trip.getCityLongitude():origin.longitude();
        LocalTime previousEnd = LocalTime.ofSecondOfDay(startLimit * 60L);
        double totalWalk = 0;

        for (int i = 0; i < ordered.size(); i++) {
            RoutePoint p = ordered.get(i);
            boolean replacing = i == index;
            BigDecimal lat = replacing ? catalog.latitude() : p.getLatitude();
            BigDecimal lon = replacing ? catalog.longitude() : p.getLongitude();
            LocalTime end = replacing ? newEnd : p.getEndTime();
            double km = planner.haversineKm(previousLat, previousLon, lat, lon);
            boolean affected = i == index || i == index + 1 || i == 0;
            var estimate = i==0 && origin==null ? new ServerRulesRouteBuilder.TransportEstimate(null,0,true) : planner.preferredTransport(km, prefs);
            Integer minutes = affected ? Integer.valueOf(estimate.minutes()) : p.getTransportMinutes();
            String mode = affected ? estimate.mode() : p.getTransportMode() == null ? null : p.getTransportMode().name();
            if (minutes == null || (mode == null && !(i==0 && origin==null)) || minutes < (i==0 && origin==null?0:1) || minutes > policy.maxTransferMinutes()
                    || p.getStartTime().toSecondOfDay() < startLimit * 60
                    || end.toSecondOfDay() > endLimit * 60 || !end.isAfter(p.getStartTime())
                    || Duration.between(previousEnd, p.getStartTime()).toMinutes() < minutes + (i == 0 ? 0 : policy.bufferMinutes()))
                throw new ConflictException("Замена нарушит время переезда или дневное расписание");
            if ("WALK".equals(mode)) totalWalk += km * 1.3;
            if (i == index && i != 0) incoming = estimate;
            if (i == index + 1) outgoing = estimate;
            previousLat = lat; previousLon = lon; previousEnd = end;
        }
        var exit=BoundaryLegs.estimate(window.destination(day.getDate(),trip.getEndDate()),previousLat,previousLon,prefs);
        if (!BoundaryLegs.fits(exit,endLimit-previousEnd.toSecondOfDay()/60,policy,prefs,totalWalk))
            throw new ConflictException("Замена нарушит время возврата или лимит пеших переездов");

        old.setExposure(ru.shturmanai.ai.PlaceExposureClassifier.classify(catalog));
        old.setDgisId(catalog.externalId());
        old.setCatalogVerifiedAt(LocalDateTime.now(ZoneOffset.UTC));
        old.setOpeningHoursChecked(CatalogOpeningHours.known(catalog.openingHours(), day.getDate()));
        old.setOpeningWindows(ru.shturmanai.ai.OpeningWindowSnapshot.capture(catalog.openingHours(),day.getDate()));
        old.setName(catalog.name());
        old.setAddress(catalog.address());
        old.setLatitude(catalog.latitude());
        old.setLongitude(catalog.longitude());
        old.setType(PointType.valueOf(planner.typeOf(catalog)));
        old.setSource(PointSource.EXTERNAL);
        old.setConfidence(null);
        old.setDescription("Выбрано пользователем из каталога 2ГИС");
        old.setEndTime(newEnd);
        old.setDurationMinutes(duration);
        old.setCostEstimate(null);
        old.setCostSource(CostSource.ESTIMATE);
        old.setCurrency(trip.getCurrency());
        setTransport(old, incoming);
        if (outgoing != null) setTransport(ordered.get(index + 1), outgoing);
        DailyPlanningService.requireUnchanged(trip,day,ordered,dailyRequest);
        trip.touchRoute();
        points.flush();
        budget.recalculate(tripId, false);
        return PointResponse.from(old);
    }

    private RoutePoint point(Long tripId, Long pointId) {
        RoutePoint point = points.findById(pointId).orElseThrow(() -> new NotFoundException("Точка не найдена"));
        days.findByIdAndTripId(point.getDayPlanId(), tripId).orElseThrow(() -> new NotFoundException("Точка не найдена"));
        return point;
    }

    private void setTransport(RoutePoint point, ServerRulesRouteBuilder.TransportEstimate estimate) {
        point.setTransportMode(estimate == null ? null : TransportMode.valueOf(estimate.mode()));
        point.setTransportMinutes(estimate == null ? null : estimate.minutes());
        point.setTransportNote(estimate == null ? null : "Оценка по расстоянию, транспортный маршрут не подтверждён");
        point.setTransportCost(null);
        point.setTransportCostSource(null);
    }
}
