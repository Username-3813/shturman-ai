package ru.shturmanai.service;

import ru.shturmanai.dto.request.AddPlaceRequest;
import ru.shturmanai.dto.response.PlaceResponse;
import ru.shturmanai.dto.response.PointPhotosResponse;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.exception.TooManyRequestsException;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.catalog.DgisCatalogClient;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Поиск мест через 2ГИС, фото точек маршрута и добавление найденного места в день.
 */
@Service
public class PlaceSearchService {

    private static final Logger log = LoggerFactory.getLogger(PlaceSearchService.class);
    private static final int MIN_QUERY_LENGTH = 2;
    private static final int MAX_QUERY_LENGTH = 120;

    private final TripService tripService;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final DgisCatalogClient catalogClient;
    private final BudgetRecalculator budgetRecalculator;
    private final ru.shturmanai.service.quota.QuotaService quotaService;
    private final ru.shturmanai.service.SwitchService switchService;
    private final int placesPerMinute;
    private final int photosLimit;

    private final Cache<String, Bucket> searchBuckets = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofMinutes(10)).maximumSize(100_000).build();

    public PlaceSearchService(TripService tripService,
                              DayPlanRepository dayPlanRepository,
                              RoutePointRepository routePointRepository,
                              DgisCatalogClient catalogClient,
                              BudgetRecalculator budgetRecalculator,
                              ru.shturmanai.service.quota.QuotaService quotaService,
                              ru.shturmanai.service.SwitchService switchService,
                              @Value("${app.rate-limit.places-per-minute:10}") int placesPerMinute,
                              @Value("${app.places.photos-limit:6}") int photosLimit) {
        this.tripService = tripService;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.catalogClient = catalogClient;
        this.budgetRecalculator = budgetRecalculator;
        this.quotaService = quotaService;
        this.switchService = switchService;
        this.placesPerMinute = placesPerMinute;
        this.photosLimit = photosLimit;
    }

    /** Поиск мест вокруг города поездки. */
    public List<PlaceResponse> search(Long userId, Long tripId, String query) {
        // Аварийный выключатель и квота поиска: 10 за минуту, 100 за сутки (НФТ-046)
        switchService.requireEnabled(ru.shturmanai.entity.ServiceSwitch.Service.PLACES);
        quotaService.consumeSearch(userId);
        Trip trip = tripService.getOwned(userId, tripId);
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.length() < MIN_QUERY_LENGTH || trimmed.length() > MAX_QUERY_LENGTH) {
            throw new BadRequestException("Поисковый запрос должен быть от " + MIN_QUERY_LENGTH
                    + " до " + MAX_QUERY_LENGTH + " символов");
        }
        checkRateLimit(userId);
        List<CatalogPlace> found = catalogClient.search(trimmed, trip.getCityLatitude(), trip.getCityLongitude());
        log.info("Поиск мест по поездке {}: «{}» → {} результатов", tripId, trimmed, found.size());
        return found.stream().map(PlaceResponse::from).toList();
    }

    /**
     * Фото точки маршрута: ищем место по запросу «город, адрес» (или названию)
     * вокруг координат самой точки и собираем фотографии.
     */
    public PointPhotosResponse photos(Long userId, Long tripId, Long pointId) {
        Trip trip = tripService.getOwned(userId, tripId);
        RoutePoint point = routePointRepository.findById(pointId)
                .filter(p -> belongsToTrip(p, tripId))
                .orElseThrow(() -> new NotFoundException("Точка не найдена"));

        String query = point.getAddress() != null && !point.getAddress().isBlank()
                ? trip.getCity() + ", " + point.getAddress()
                : trip.getCity() + ", " + point.getName();
        BigDecimal lat = point.getLatitude() != null ? point.getLatitude() : trip.getCityLatitude();
        BigDecimal lon = point.getLongitude() != null ? point.getLongitude() : trip.getCityLongitude();
        List<String> photos = catalogClient.photos(query, lat, lon);
        return new PointPhotosResponse(pointId, photos.stream().limit(photosLimit).toList());
    }

    /** Добавление места из поиска 2ГИС в конец дня маршрута. */
    @Transactional
    public PointResponse addPlaceToDay(Long userId, Long tripId, Long dayId, AddPlaceRequest request) {
        Trip trip = tripService.getOwnedEditable(userId, tripId);
        DayPlan day = dayPlanRepository.findByIdAndTripId(dayId, tripId)
                .orElseThrow(() -> new NotFoundException("День не найден"));

        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty()) throw new BadRequestException("Название места не должно быть пустым");
        BigDecimal lat = request.latitude().setScale(6, RoundingMode.HALF_UP);
        BigDecimal lon = request.longitude().setScale(6, RoundingMode.HALF_UP);

        RoutePoint point = new RoutePoint();
        point.setDayPlanId(day.getId());
        point.setType(mapType(request.rubrics()));
        point.setName(name);
        point.setAddress(blankToNull(request.address()));
        point.setLatitude(lat);
        point.setLongitude(lon);
        point.setCostEstimate(BigDecimal.ZERO);
        point.setSource(PointSource.EXTERNAL);
        point.setOrderIndex(routePointRepository.findMaxOrderIndex(day.getId()) + 1);
        routePointRepository.save(point);
        // Стоимость места нулевая, но пересчёт держит снимок бюджета актуальным
        budgetRecalculator.recalculate(tripId, false);
        log.info("Место «{}» добавлено в день {} поездки {}", name, day.getDayNumber(), tripId);
        return PointResponse.from(point);
    }

    private boolean belongsToTrip(RoutePoint point, Long tripId) {
        if (point.getDayPlanId() == null) return false;
        return dayPlanRepository.findById(point.getDayPlanId())
                .map(DayPlan::getTripId)
                .map(tripId::equals)
                .orElse(false);
    }

    private void checkRateLimit(Long userId) {
        Bucket bucket = searchBuckets.get(String.valueOf(userId),
                key -> Bucket.builder()
                        .addLimit(l -> l.capacity(placesPerMinute).refillIntervally(placesPerMinute, Duration.ofMinutes(1)))
                        .build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long seconds = Math.max(1, (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L);
            throw new TooManyRequestsException(
                    "Слишком много поисковых запросов. Подожди " + seconds + " сек.", seconds);
        }
    }

    // Видим в пакете для юнит-тестов
    static PointType mapType(List<String> rubrics) {
        if (rubrics == null || rubrics.isEmpty()) return PointType.CUSTOM;
        String joined = String.join(" ", rubrics).toLowerCase(Locale.ROOT).replace('ё', 'е');
        if (matches(joined, "музе", "театр", "памятник", "галер", "собор", "храм", "церкв",
                "мечет", "крепост", "кремль", "зоопарк", "планетар", "достопримечатель",
                "библиотек", "филармон", "цирк", "маяк", "усадьб")) return PointType.ATTRACTION;
        if (matches(joined, "кафе", "ресторан", "столов", "пицц", "кофейн", "фастфуд",
                "суши", "пекар", "еда")) return PointType.FOOD;
        if (matches(joined, "аквапарк", "аттракцион", "развлеч", "концерт", "стадион")) return PointType.EVENT;
        if (matches(joined, "парк", "сквер", "сад", "пляж", "набереж", "прогул", "канатн")) return PointType.WALK;
        if (matches(joined, "магазин", "торгов", "молл", "рынок", "аутлет", "ярмарк")) return PointType.SHOPPING;
        return PointType.CUSTOM;
    }

    private static boolean matches(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) return true;
        }
        return false;
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
}
