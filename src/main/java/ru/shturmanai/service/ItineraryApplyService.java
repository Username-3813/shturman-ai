package ru.shturmanai.service;

import ru.shturmanai.ai.AiRouteValidator;
import ru.shturmanai.ai.RouteGenerationRequest;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.integration.geocoding.GeocodingClient;
import ru.shturmanai.integration.geocoding.GeocodeResult;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.DayWeatherRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;

@Service
public class ItineraryApplyService {

    private static final Logger log = LoggerFactory.getLogger(ItineraryApplyService.class);
    private static final int MAX_MESSAGE_LENGTH = 2000;

    private final AiGenerationJobRepository jobRepository;
    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final DayWeatherRepository dayWeatherRepository;
    private final AiRouteValidator validator;
    private final BudgetRecalculator budgetRecalculator;
    private final GeocodingClient geocodingClient;
    private final JsonMapper jsonMapper;
    private final AiJobService jobService;
    private final SwitchService switchService;

    public ItineraryApplyService(AiGenerationJobRepository jobRepository,
                                TripRepository tripRepository,
                                DayPlanRepository dayPlanRepository,
                                RoutePointRepository routePointRepository,
                                DayWeatherRepository dayWeatherRepository,
                                AiRouteValidator validator,
                                BudgetRecalculator budgetRecalculator,
                                GeocodingClient geocodingClient,
                                JsonMapper jsonMapper,
                                AiJobService jobService,
                                SwitchService switchService) {
        this.jobRepository = jobRepository;
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.dayWeatherRepository = dayWeatherRepository;
        this.validator = validator;
        this.budgetRecalculator = budgetRecalculator;
        this.geocodingClient = geocodingClient;
        this.jsonMapper = jsonMapper;
        this.jobService = jobService;
        this.switchService = switchService;
    }

    public record PreparedRoute(AiRouteValidator.ValidatedRoute route,
                                Map<AiRouteValidator.ValidPoint, BigDecimal[]> coordinates) { }

    /** Валидация и прежнее уточнение координат выполняются без транзакции записи. */
    public PreparedRoute prepare(Long jobId, String rawResponse, RouteGenerationRequest request) {
        AiRouteValidator.ValidatedRoute route = validator.validate(rawResponse, request);
        Map<AiRouteValidator.ValidPoint, BigDecimal[]> coordinates = new HashMap<>();
        for (var day : route.days()) {
            for (var point : day.points()) {
                jobService.requireCurrent(jobId);
                switchService.requireEnabled(ServiceSwitch.Service.GENERATION);
                if (switchService.isEnabled(ServiceSwitch.Service.GEOCODER)) {
                    BigDecimal[] real = geocodePoint(point, request.city());
                    if (real != null) coordinates.put(point, real);
                }
            }
        }
        return new PreparedRoute(route, coordinates);
    }

    /**
     * Применяет результат генерации (ТЗ 5.0, ГТ-039, КА-033):
     * итог записывается одной транзакцией при совпадении версии маршрута
     * и действующем статусе поездки. При расхождении задача получает
     * ROUTE_CHANGED, текущий маршрут остаётся без изменений.
     */
    @Transactional
    public void apply(Long jobId, String rawResponse, ru.shturmanai.entity.SelectionMode selectionMode,
                      WeatherForecast weather, PreparedRoute prepared) {
        Long tripId = jobRepository.findTripId(jobId).orElse(null);
        if (tripId == null) return;
        // Порядок блокировок совпадает с claimNext/failExpired: сначала поездка, затем задача.
        Trip trip = tripRepository.findByIdForUpdate(tripId).orElse(null);
        AiGenerationJob job = jobRepository.findByIdForUpdate(jobId).orElse(null);
        if (trip == null || job == null || job.getStatus() != AiJobStatus.RUNNING) return;
        if (jobService.executionExpired(job)) { fail(job, trip, "JOB_TIMEOUT: истёк срок исполнения"); return; }

        job.setResponsePayload(rawResponse);
        RouteGenerationRequest request = jsonMapper.readValue(job.getRequestPayload(), RouteGenerationRequest.class).withWeather(weather);
        job.setRequestPayload(jsonMapper.writeValueAsString(request));
        job.setSelectionMode(selectionMode);

        if (!trip.getStatus().isRouteEditable()) { fail(job, trip, "Статус поездки изменился, маршрут не сохранен"); return; }
        // ГТ-039: версия маршрута на момент применения должна совпадать с зафиксированной
        if (job.getExpectedRouteVersion() != null
                && !job.getExpectedRouteVersion().equals(trip.getVersion())) {
            fail(job, trip, "ROUTE_CHANGED: маршрут изменился во время генерации, результат отклонён");
            return;
        }
        if (!request.startDate().equals(trip.getStartDate()) || !request.endDate().equals(trip.getEndDate())
                || !request.city().equals(trip.getCity())) {
            fail(job, trip, "Даты или город поездки изменились во время генерации, маршрут не сохранен"); return;
        }
        if (!request.regenerate() && dayPlanRepository.existsByTripId(trip.getId())) {
            fail(job, trip, "Маршрут был изменен во время генерации, результат не сохранен"); return;
        }

        AiRouteValidator.ValidatedRoute route = prepared.route();

        dayPlanRepository.deleteAllForTrip(trip.getId());
        dayWeatherRepository.deleteAllForTrip(trip.getId());
        saveWeatherSnapshot(trip.getId(), request.weather());

        for (AiRouteValidator.ValidDay validDay : route.days()) {
            DayPlan day = new DayPlan();
            day.setTripId(trip.getId());
            day.setDate(validDay.date());
            day.setDayNumber((int) ChronoUnit.DAYS.between(trip.getStartDate(), validDay.date()) + 1);
            day.setTitle(validDay.title());
            day.setSummary(validDay.summary());
            DayPlan savedDay = dayPlanRepository.save(day);

            List<RoutePoint> points = new ArrayList<>();
            int orderIndex = 1;
            for (AiRouteValidator.ValidPoint validPoint : validDay.points()) {
                RoutePoint point = new RoutePoint();
                point.setDayPlanId(savedDay.getId());
                point.setType(validPoint.type());
                point.setName(validPoint.name());
                point.setDescription(validPoint.description());
                point.setAddress(validPoint.address());
                // Источник стоимости и валюта обязательны (8.2, ФТ-007, КА-025)
                point.setCostSource(ru.shturmanai.entity.CostSource.ESTIMATE);
                point.setCurrency(trip.getCurrency());
                // Результат геокодирования получен до транзакции записи.
                BigDecimal[] realCoords = prepared.coordinates().get(validPoint);
                if (realCoords != null) {
                    point.setLatitude(realCoords[0]);
                    point.setLongitude(realCoords[1]);
                } else {
                    point.setLatitude(validPoint.latitude());
                    point.setLongitude(validPoint.longitude());
                }
                point.setStartTime(validPoint.start());
                point.setEndTime(validPoint.end());
                point.setDurationMinutes(validPoint.durationMinutes());
                point.setCostEstimate(validPoint.cost());
                if (validPoint.transportFromPrevious() != null) {
                    point.setTransportMode(validPoint.transportFromPrevious().mode());
                    point.setTransportMinutes(validPoint.transportFromPrevious().minutes());
                    point.setTransportCost(validPoint.transportFromPrevious().cost());
                    point.setTransportNote(validPoint.transportFromPrevious().note());
                    // Переезд в резервном режиме — оценка по расстоянию (ГТ-052)
                    point.setTransportCostSource(selectionMode == ru.shturmanai.entity.SelectionMode.SERVER_RULES
                            ? ru.shturmanai.entity.CostSource.ESTIMATE
                            : ru.shturmanai.entity.CostSource.ESTIMATE);
                }
                point.setOrderIndex(orderIndex++);
                point.setSource(selectionMode == ru.shturmanai.entity.SelectionMode.SERVER_RULES
                        ? PointSource.SERVER : PointSource.AI);
                point.setConfidence(validPoint.confidence());
                points.add(point);
            }
            routePointRepository.saveAll(points);
        }
        // Если срок истёк на сохранении, откатить весь маршрут, а worker отметит задачу FAILED.
        if (jobService.executionExpired(job)) throw new RouteChangedException("JOB_TIMEOUT: истёк срок исполнения");
        // ГТ-038: правка маршрута увеличивает общую версию в той же транзакции
        trip.touchRoute();
        budgetRecalculator.recalculate(trip.getId(), false);
        boolean partial = !route.problems().isEmpty();
        List<String> warnings = new ArrayList<>(route.warnings());
        if (selectionMode == ru.shturmanai.entity.SelectionMode.SERVER_RULES) {
            warnings.add("AI_FALLBACK: маршрут построен серверным отбором без нейросети (ГТ-065)");
        }
        if (jobService.executionExpired(job)) throw new RouteChangedException("JOB_TIMEOUT: истёк срок исполнения");
        jobService.completeResultReservation(job);
        job.setStatus(partial ? AiJobStatus.PARTIAL : AiJobStatus.SUCCEEDED);
        job.setWarnings(jsonMapper.writeValueAsString(warnings));
        job.setErrorMessage(partial ? truncate(String.join("; ", route.problems())) : null);
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));

        if (trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.READY);
    }

    /**
     * Геокодирует адрес через настроенный клиент.
     * Возвращает [latitude, longitude] или null, если адрес не найден.
     */
    private BigDecimal[] geocodePoint(AiRouteValidator.ValidPoint point, String city) {
        String address = point.address();
        if (address == null || address.isBlank()) {
            return null;
        }
        try {
            String fullAddress = address.contains(city) ? address : city + ", " + address;
            GeocodeResult result = geocodingClient.geocodeAddress(fullAddress);
            return new BigDecimal[]{result.latitude(), result.longitude()};
        } catch (Exception e) {
            log.warn("Не удалось геокодировать адрес '{}': {}", address, e.getMessage());
            return null;
        }
    }

    private void saveWeatherSnapshot(Long tripId, WeatherForecast weather) {
        if (weather == null || weather.days() == null || weather.days().isEmpty()) return;
        List<DayWeather> records = new ArrayList<>();
        for (WeatherForecast.DayForecast day : weather.days()) {
            DayWeather entity = new DayWeather();
            entity.setTripId(tripId);
            entity.setDate(day.date());
            entity.setTemperatureMin(day.temperatureMin());
            entity.setTemperatureMax(day.temperatureMax());
            entity.setPrecipitationMm(day.precipitationMm());
            entity.setPrecipitationProb(day.precipitationProb());
            entity.setWindSpeedMax(day.windSpeedMax());
            entity.setWeatherCode(day.weatherCode());
            entity.setDescription(day.description());
            entity.setSource(weather.city() == null ? "UNKNOWN" : weather.city().toUpperCase(Locale.ROOT));
            records.add(entity);
        }
        dayWeatherRepository.saveAll(records);
    }

    private void fail(AiGenerationJob job, Trip trip, String message) {
        jobService.releaseResultReservation(job);
        job.setStatus(AiJobStatus.FAILED);
        job.setErrorMessage(truncate(message));
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
        if (trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.DRAFT);
    }

    private String truncate(String message) {
        return message.length() > MAX_MESSAGE_LENGTH ? message.substring(0, MAX_MESSAGE_LENGTH) : message;
    }
}