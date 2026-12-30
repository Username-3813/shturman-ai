package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import ru.shturmanai.dto.request.ReplacePointRequest;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;

import java.util.Objects;

/** Проверка прав и версии до платного запроса; повторная проверка в транзакции записи. */
@Service
public class CatalogPointService {
    private final TripService trips;
    private final RoutePointRepository points;
    private final DayPlanRepository days;
    private final PlaceSearchService places;
    private final CatalogPointWriter writer;

    public CatalogPointService(TripService trips, RoutePointRepository points, DayPlanRepository days,
                               PlaceSearchService places, CatalogPointWriter writer) {
        this.trips = trips; this.points = points; this.days = days; this.places = places; this.writer = writer;
    }

    public PointResponse replace(Long userId, Long tripId, Long pointId, ReplacePointRequest request) {
        Trip trip = trips.getOwnedEditable(userId, tripId);
        checkVersion(trip, request.expectedRouteVersion());
        RoutePoint point = points.findById(pointId)
                .orElseThrow(() -> new NotFoundException("Точка не найдена"));
        days.findByIdAndTripId(point.getDayPlanId(), tripId).orElseThrow(() -> new NotFoundException("Точка не найдена"));
        checkReplaceable(point);
        // Проверка до платного вызова: замена предыдущего места изменит обе границы забронированного переезда.
        var ordered = points.findByDayPlanIdOrderByOrderIndex(point.getDayPlanId());
        for (int i = 0; i + 1 < ordered.size(); i++)
            if (Objects.equals(ordered.get(i).getId(), pointId) && ordered.get(i + 1).hasTransportBooking())
                throw new ConflictException("Замена затрагивает забронированный переезд к следующей точке");
        if (Objects.equals(point.getDgisId(), request.externalId()))
            throw new ConflictException("Это то же место");
        if (point.getStartTime() == null || point.getEndTime() == null)
            throw new ConflictException("Точка не имеет интервала посещения");
        if (points.findByDayPlanTripIdOrderByOrder(tripId).stream()
                .anyMatch(p -> Objects.equals(request.externalId(), p.getDgisId())))
            throw new ConflictException("Это место уже есть в маршруте");
        if (!Boolean.TRUE.equals(request.allowRevisit())
                && !points.findVisitedIds(userId, java.util.List.of(request.externalId())).isEmpty())
            throw new ConflictException("Место уже посещено. Для повторного посещения требуется подтверждение");
        // Без блокировки поездки и без транзакции записи.
        var catalog = places.verifiedPlace(userId, trip, request.externalId());
        return writer.replace(userId, tripId, pointId, request, catalog);
    }

    static void checkVersion(Trip trip, Long version) {
        if (version == null || !Objects.equals(trip.getVersion(), version))
            throw new RouteChangedException("ROUTE_CHANGED: обнови маршрут и подтверди действие");
    }

    static void checkReplaceable(RoutePoint point) {
        if (point.isFixedTime()) throw new ConflictException("Сначала сними фиксацию времени");
        if (point.hasBooking()) throw new ConflictException("Сначала сними защиту билета или брони");
        if (point.isRequiredPlace() || point.isVisited() || point.isPinned() || point.isManualTransport()
                || point.getTransportCost() != null)
            throw new ConflictException("Защищённую точку или точку с ручным переездом нельзя заменить");
    }
}
