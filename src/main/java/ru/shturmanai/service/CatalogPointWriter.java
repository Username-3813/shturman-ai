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

    public CatalogPointWriter(TripService trips, RoutePointRepository points, DayPlanRepository days,
                              ServerRulesRouteBuilder planner, BudgetRecalculator budget, JsonMapper json,
                              PlannerProfileService profiles) {
        this.trips = trips; this.points = points; this.days = days; this.planner = planner; this.budget = budget; this.json = json; this.profiles=profiles;
    }

    @Transactional
    public PointResponse addToDay(Long userId, Long tripId, Long dayId, Long expectedVersion,
                                  AddPlaceRequest request, CatalogPlace verified) {
        Trip trip = trips.lockOwnedEditable(userId, tripId);
        CatalogPointService.checkVersion(trip, expectedVersion);
        if (trip.getLogistics()!=null || trip.getDailyPlanning()!=null) throw new ConflictException("Добавление точки без расписания недоступно при настроенных дневных ограничениях");
        DayPlan day = days.findByIdAndTripId(dayId, tripId).orElseThrow(() -> new NotFoundException("День не найден"));
        if (trip.isRestDay(day.getDate())) throw new ConflictException("Сначала сними отметку дня отдыха");
        if (verified == null && request.externalId() != null && !request.externalId().isBlank())
            throw new BadRequestException("Место не подтверждено каталогом");
        if (verified != null && (!verified.externalId().equals(request.externalId())
                || points.findByDayPlanTripIdOrderByOrder(tripId).stream()
                    .anyMatch(p -> verified.externalId().equals(p.getDgisId()))))
            throw new ConflictException("Это место уже есть в маршруте или ID изменился");
        RoutePoint point = new RoutePoint();
        point.setDayPlanId(day.getId());
        point.setSource(PointSource.USER);
        if (verified == null) {
            point.setName(request.name().trim());
            point.setAddress(request.address() == null || request.address().isBlank() ? null : request.address().trim());
            point.setLatitude(request.latitude().setScale(6, java.math.RoundingMode.HALF_UP));
            point.setLongitude(request.longitude().setScale(6, java.math.RoundingMode.HALF_UP));
            point.setType(PlaceSearchService.mapType(request.rubrics()));
        } else {
            point.setSource(PointSource.EXTERNAL);
            point.setName(verified.name());
            point.setAddress(verified.address());
            point.setLatitude(verified.latitude());
            point.setLongitude(verified.longitude());
            point.setType(PlaceSearchService.mapType(verified.rubrics()));
            point.setExposure(ru.shturmanai.ai.PlaceExposureClassifier.classify(verified));
            point.setDgisId(verified.externalId());
            point.setCatalogVerifiedAt(LocalDateTime.now(ZoneOffset.UTC));
            point.setOpeningWindows(ru.shturmanai.ai.OpeningWindowSnapshot.capture(verified.openingHours(),day.getDate()));
        }
        point.setCostEstimate(null);
        point.setCurrency(trip.getCurrency());
        point.setOrderIndex(points.findMaxOrderIndex(day.getId()) + 1);
        RoutePoint saved = points.save(point);
        trip.touchRoute();
        points.flush();
        budget.recalculate(tripId, false);
        return PointResponse.from(saved);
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
