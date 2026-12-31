package ru.shturmanai.service;

import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.dto.request.UpdateTransportRequest;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Ручное редактирование дороги между точками маршрута.
 * Участок дороги хранится на точке и описывает путь ОТ предыдущей точки К данной,
 * поэтому режим правки доступен у любой точки, кроме первой в дне (у первой участка нет).
 */
@Service
public class RoutePointService {

    /** Разумный верхний предел времени в пути, как и при валидации ответа AI. */
    static final int MAX_TRANSPORT_MINUTES = 480;
    private static final BigDecimal COST_HARD_LIMIT = new BigDecimal("1000000000");

    private final TripService tripService;
    private final RoutePointRepository routePointRepository;
    private final DayPlanRepository dayPlanRepository;
    private final BudgetRecalculator budgetRecalculator;

    public RoutePointService(TripService tripService,
                             RoutePointRepository routePointRepository,
                             DayPlanRepository dayPlanRepository,
                             BudgetRecalculator budgetRecalculator) {
        this.tripService = tripService;
        this.routePointRepository = routePointRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.budgetRecalculator = budgetRecalculator;
    }

    /**
     * Обновляет дорогу от предыдущей точки. mode = null убирает участок целиком.
     * Возвращает обновлённую точку; бюджет поездки пересчитывается,
     * потому что стоимость дороги входит в категорию «Транспорт».
     */
    @Transactional
    public PointResponse updateTransport(Long userId, Long tripId, Long pointId, UpdateTransportRequest request) {
        if (request == null || (request.mode() == null)) {
            return clearTransport(userId, tripId, pointId, request == null ? null : request.expectedRouteVersion());
        }
        var trip = tripService.lockOwnedEditable(userId, tripId);
        if(request.expectedRouteVersion()!=null) CatalogPointService.checkVersion(trip,request.expectedRouteVersion());
        if(trip.getDailyPlanning()!=null) throw new ru.shturmanai.exception.ConflictException("Изменение дороги требует пересчёта дневных интервалов");

        if (request.minutes() == null) {
            throw new BadRequestException("Укажи время в пути в минутах");
        }
        if (request.minutes() < 1 || request.minutes() > MAX_TRANSPORT_MINUTES) {
            throw new BadRequestException("Время в пути — от 1 до " + MAX_TRANSPORT_MINUTES + " минут");
        }
        BigDecimal cost = request.cost();
        if (cost != null && cost.signum() < 0) {
            throw new BadRequestException("Стоимость проезда не может быть отрицательной");
        }
        if (cost != null && cost.compareTo(COST_HARD_LIMIT) >= 0) {
            throw new BadRequestException("Стоимость проезда выходит за допустимые пределы");
        }
        if (request.note() != null && request.note().strip().length() > 255) {
            throw new BadRequestException("Подсказка не длиннее 255 символов");
        }
        RoutePoint point = loadPoint(pointId, tripId);
        if (trip.getLogistics()!=null) {
            var ordered=routePointRepository.findByDayPlanIdOrderByOrderIndex(point.getDayPlanId());
            int index=java.util.stream.IntStream.range(0,ordered.size()).filter(i->java.util.Objects.equals(ordered.get(i).getId(),pointId)).findFirst().orElse(-1);
            if (index<=0 || ordered.get(index-1).getEndTime()==null || point.getStartTime()==null
                    || java.time.Duration.between(ordered.get(index-1).getEndTime(),point.getStartTime()).toMinutes()<request.minutes()
                    || (request.mode()==TransportMode.WALK && point.getTransportMode()!=TransportMode.WALK))
                throw new ru.shturmanai.exception.ConflictException("Переезд не помещается в расписание или требует повторного расчёта пешей нагрузки");
            // Режимы с пересчитанной длительностью могут нарушить буфер темпа; не увеличиваем текущую оценку.
            if (point.getTransportMinutes()==null || request.minutes()>point.getTransportMinutes())
                throw new ru.shturmanai.exception.ConflictException("Увеличение длительности требует повторного расчёта маршрута");
        }
        if (budgetRecalculator.hasLinkedExpenses(pointId,ru.shturmanai.entity.BudgetArticleKind.TRANSPORT))
            throw new BadRequestException("К переезду привязан расход. Сначала исправь связь расхода");
        point.setManualTransport(true);
        point.setTransportMode(request.mode());
        point.setTransportMinutes(request.minutes());
        point.setTransportCost(cost == null ? null : cost.setScale(2, RoundingMode.HALF_UP));
        point.setTransportCostSource(cost == null ? null : ru.shturmanai.entity.CostSource.MANUAL);
        point.setTransportNote(normalizeNote(request.note()));
        RoutePoint saved = routePointRepository.saveAndFlush(point);
        trip.touchRoute();
        budgetRecalculator.recalculate(tripId, false);
        return PointResponse.from(saved);
    }

    /** Убирает участок дороги у точки (например, если две точки пешком идут как одна прогулка). */
    @Transactional
    public PointResponse clearTransport(Long userId, Long tripId, Long pointId) {
        return clearTransport(userId,tripId,pointId,null);
    }
    private PointResponse clearTransport(Long userId,Long tripId,Long pointId,Long expectedVersion) {
        var trip = tripService.lockOwnedEditable(userId, tripId);
        if(expectedVersion!=null) CatalogPointService.checkVersion(trip,expectedVersion);
        if(trip.getDailyPlanning()!=null) throw new ru.shturmanai.exception.ConflictException("Изменение дороги требует пересчёта дневных интервалов");
        if (trip.getLogistics()!=null) throw new ru.shturmanai.exception.ConflictException("Ручное изменение переезда требует повторной проверки логистики");
        RoutePoint point = loadPoint(pointId, tripId);
        if (budgetRecalculator.hasLinkedExpenses(pointId,ru.shturmanai.entity.BudgetArticleKind.TRANSPORT))
            throw new BadRequestException("К переезду привязан расход. Сначала исправь связь расхода");
        point.setManualTransport(true);
        point.setTransportMode(null);
        point.setTransportMinutes(null);
        point.setTransportCost(null);
        point.setTransportCostSource(null);
        point.setTransportNote(null);
        RoutePoint saved = routePointRepository.saveAndFlush(point);
        trip.touchRoute();
        budgetRecalculator.recalculate(tripId, false);
        return PointResponse.from(saved);
    }

    private RoutePoint loadPoint(Long pointId, Long tripId) {
        RoutePoint point = routePointRepository.findById(pointId)
                .orElseThrow(() -> new NotFoundException("Точка не найдена"));
        dayPlanRepository.findByIdAndTripId(point.getDayPlanId(), tripId)
                .orElseThrow(() -> new NotFoundException("Точка не найдена"));
        if (point.isFixedTime()) throw new ru.shturmanai.exception.ConflictException("Сначала сними фиксацию времени");
        if (point.hasBooking()) throw new ru.shturmanai.exception.ConflictException("Точка или переезд защищены билетом или бронью");
        if (point.isVisited()) throw new BadRequestException("Посещённую точку нельзя изменить");
        if (point.getOrderIndex() <= 1 && point.getTransportMode() == null) {
            // первая точка дня без участка дороги — править нечего
            throw new BadRequestException("У первой точки дня нет дороги от предыдущей");
        }
        return point;
    }

    private String normalizeNote(String note) {
        if (note == null) return null;
        String trimmed = note.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
