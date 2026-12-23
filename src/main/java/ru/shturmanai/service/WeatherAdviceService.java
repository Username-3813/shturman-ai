package ru.shturmanai.service;

import ru.shturmanai.service.provider.ProviderCallContext;

import ru.shturmanai.ai.AiClient;
import ru.shturmanai.ai.AiResponseException;
import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.ai.WeatherAdviceRequest;
import ru.shturmanai.ai.WeatherAdviceResult;
import ru.shturmanai.dto.response.WeatherAdviceResponse;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.WeatherAdvice;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.DayWeatherRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.WeatherAdviceRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

@Service
public class WeatherAdviceService {

    private static final Logger log = LoggerFactory.getLogger(WeatherAdviceService.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter RU_DATE = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("ru"));

    private final TripService tripService;
    private final WeatherAdviceRepository weatherAdviceRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final DayWeatherRepository dayWeatherRepository;
    private final WeatherClient weatherClient;
    private final AiClient aiClient;
    private final JsonMapper jsonMapper;
    private final ru.shturmanai.service.quota.QuotaService quotaService;
    private final ru.shturmanai.service.SwitchService switchService;
    private final long timeoutSeconds;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public WeatherAdviceService(TripService tripService,
                                WeatherAdviceRepository weatherAdviceRepository,
                                DayPlanRepository dayPlanRepository,
                                RoutePointRepository routePointRepository,
                                DayWeatherRepository dayWeatherRepository,
                                WeatherClient weatherClient,
                                AiClient aiClient,
                                JsonMapper jsonMapper,
                                ru.shturmanai.service.quota.QuotaService quotaService,
                                ru.shturmanai.service.SwitchService switchService,
                                @Value("${app.ai.chat-timeout-seconds}") long timeoutSeconds) {
        this.quotaService = quotaService;
        this.switchService = switchService;
        this.tripService = tripService;
        this.weatherAdviceRepository = weatherAdviceRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.dayWeatherRepository = dayWeatherRepository;
        this.weatherClient = weatherClient;
        this.aiClient = aiClient;
        this.jsonMapper = jsonMapper;
        this.timeoutSeconds = timeoutSeconds;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /**
     * Последний сохранённый совет. Если совет ещё не запрашивался — null.
     */
    @Transactional(readOnly = true)
    public WeatherAdviceResponse find(Long userId, Long tripId) {
        tripService.getOwned(userId, tripId);
        WeatherAdvice stored = weatherAdviceRepository.findFirstByTripIdOrderByIdDesc(tripId).orElse(null);
        if (stored == null) return null;
        return toResponse(tripId, stored);
    }

    /**
     * Генерирует совет по погоде заново (актуальный прогноз + текущий план) и сохраняет его.
     */
    @Transactional
    public WeatherAdviceResponse generate(Long userId, Long tripId) {
        Trip trip = tripService.requireOwner(userId, tripId);
        // Квота погодных советов: 3 за сутки (НФТ-046); ИИ должен быть включён
        quotaService.consume(userId, ru.shturmanai.service.quota.QuotaType.WEATHER_ADVICE);
        switchService.requireEnabled(ru.shturmanai.entity.ServiceSwitch.Service.AI);
        WeatherForecast forecast = fetchWeather(trip);
        if (forecast == null) {
            throw new BusinessRuleException("Прогноз погоды недоступен, совет составить нельзя. Попробуй позже");
        }

        WeatherAdviceRequest aiRequest = buildRequest(trip, forecast);
        WeatherAdviceResult result = callAi(aiRequest);

        List<WeatherAdviceResponse.DayAdviceResponse> days = new ArrayList<>();
        for (LocalDate date = trip.getStartDate(); !date.isAfter(trip.getEndDate()); date = date.plusDays(1)) {
            final LocalDate current = date;
            boolean hasForecast = forecast.days().stream().anyMatch(d -> current.equals(d.date()));
            WeatherAdviceResult.DayAdvice advice = hasForecast ? result.days().stream()
                    .filter(d -> current.toString().equals(d.date()))
                    .findFirst()
                    .orElse(new WeatherAdviceResult.DayAdvice(current.toString(), "WATCH", "Нет оценки для этого дня"))
                    : new WeatherAdviceResult.DayAdvice(current.toString(), "WATCH", "Нет прогноза для этого дня");
            days.add(new WeatherAdviceResponse.DayAdviceResponse(current.toString(), advice.verdict(), advice.advice()));
        }

        WeatherAdvice stored = weatherAdviceRepository.findFirstByTripIdOrderByIdDesc(tripId).orElse(null);
        String payload = jsonMapper.writeValueAsString(Map.of(
                "days", days,
                "general", result.general() == null ? "" : result.general()));
        if (stored == null) {
            stored = weatherAdviceRepository.save(new WeatherAdvice(tripId, payload));
        } else {
            stored.setPayload(payload);
            stored.setGeneratedAt(LocalDateTime.now(java.time.ZoneOffset.UTC));
            stored = weatherAdviceRepository.save(stored);
        }
        log.info("Совет по погоде для поездки {} обновлён ({} дней)", tripId, days.size());
        return WeatherAdviceResponse.of(tripId, days, result.general(), stored.getGeneratedAt());
    }

    private WeatherAdviceRequest buildRequest(Trip trip, WeatherForecast forecast) {
        Map<LocalDate, DayPlan> daysByDate = dayPlanRepository.findByTripIdOrderByDayNumber(trip.getId()).stream()
                .collect(Collectors.toMap(DayPlan::getDate, d -> d, (a, b) -> a));

        Map<Long, List<RoutePoint>> pointsByDay = daysByDate.isEmpty() ? Map.of() :
                routePointRepository.findByDayPlanIdInOrderByOrderIndex(daysByDate.values().stream().map(DayPlan::getId).toList())
                        .stream().collect(Collectors.groupingBy(RoutePoint::getDayPlanId,
                                Collectors.collectingAndThen(Collectors.toList(), list -> list)));

        Map<LocalDate, WeatherForecast.DayForecast> weatherByDate = forecast.days().stream()
                .collect(Collectors.toMap(WeatherForecast.DayForecast::date, d -> d, (a, b) -> a, HashMap::new));

        List<WeatherAdviceRequest.DayContext> contexts = new ArrayList<>();
        for (LocalDate date = trip.getStartDate(); !date.isAfter(trip.getEndDate()); date = date.plusDays(1)) {
            WeatherForecast.DayForecast weather = weatherByDate.get(date);
            List<String> points = new ArrayList<>();
            DayPlan dayPlan = daysByDate.get(date);
            if (dayPlan != null) {
                for (RoutePoint point : pointsByDay.getOrDefault(dayPlan.getId(), List.of())) {
                    StringBuilder sb = new StringBuilder();
                    if (point.getStartTime() != null) sb.append(TIME.format(point.getStartTime())).append(" ");
                    sb.append(point.getName());
                    if (point.getTransportMode() != null && point.getTransportMinutes() != null) {
                        sb.append(" (добраться: ").append(transportLabel(point.getTransportMode()))
                                .append(", ").append(point.getTransportMinutes()).append(" мин)");
                    }
                    points.add(sb.toString());
                }
            }
            contexts.add(new WeatherAdviceRequest.DayContext(
                    date.toString(), weatherSummary(date, weather), points));
        }
        return new WeatherAdviceRequest(trip.getId(), trip.getCity(), contexts);
    }

    private String weatherSummary(LocalDate date, WeatherForecast.DayForecast weather) {
        if (weather == null) return "нет данных";
        StringBuilder sb = new StringBuilder(RU_DATE.format(date));
        if (weather.description() != null && !weather.description().isBlank()) sb.append(", ").append(weather.description());
        if (weather.temperatureMin() != null && weather.temperatureMax() != null)
            sb.append(sb.isEmpty() ? "" : ", ").append(weather.temperatureMin().stripTrailingZeros().toPlainString())
                    .append("…").append(weather.temperatureMax().stripTrailingZeros().toPlainString()).append(" °C");
        if (weather.precipitationProb() != null && weather.precipitationProb() > 0)
            sb.append(sb.isEmpty() ? "" : ", ").append("вероятность осадков ").append(weather.precipitationProb()).append("%");
        if (weather.precipitationMm() != null && weather.precipitationMm().signum() > 0)
            sb.append(sb.isEmpty() ? "" : ", ").append("до ").append(weather.precipitationMm().stripTrailingZeros().toPlainString()).append(" мм осадков");
        if (weather.windSpeedMax() != null)
            sb.append(sb.isEmpty() ? "" : ", ").append("ветер до ").append(weather.windSpeedMax().stripTrailingZeros().toPlainString()).append(" км/ч");
        String result = sb.toString();
        return result.isEmpty() ? "нет данных" : result;
    }

    private String transportLabel(TransportMode mode) {
        return switch (mode) {
            case WALK -> "пешком";
            case METRO -> "метро";
            case BUS -> "автобус";
            case TROLLEY -> "троллейбус";
            case TRAM -> "трамвай";
            case TAXI -> "такси";
            case CAR -> "на машине";
            case TRAIN -> "электричка";
            case BIKE -> "велосипед";
            case OTHER -> "транспорт";
        };
    }

    private WeatherForecast fetchWeather(Trip trip) {
        try {
            WeatherForecast forecast = weatherClient.getForecast(
                    trip.getCityLatitude(), trip.getCityLongitude(), trip.getStartDate(), trip.getEndDate());
            if (forecast != null && forecast.days() != null && !forecast.days().isEmpty()) return forecast;
        } catch (Exception e) {
            log.info("Живой прогноз для совета поездки {}: {}", trip.getId(), e.getMessage());
        }
        List<DayWeather> saved = dayWeatherRepository.findByTripIdOrderByDate(trip.getId());
        if (saved.isEmpty()) return null;
        List<WeatherForecast.DayForecast> days = saved.stream()
                .map(w -> new WeatherForecast.DayForecast(w.getDate(), w.getTemperatureMin(), w.getTemperatureMax(),
                        w.getPrecipitationMm(), w.getPrecipitationProb(), w.getWindSpeedMax(),
                        w.getWeatherCode(), w.getDescription()))
                .toList();
        return new WeatherForecast(null, trip.getStartDate(), trip.getEndDate(), days);
    }

    private WeatherAdviceResult callAi(WeatherAdviceRequest request) {
        var providerContext = ProviderCallContext.capture();
        CompletableFuture<WeatherAdviceResult> future = CompletableFuture.supplyAsync(
                () -> providerContext.call(() -> aiClient.generateWeatherAdvice(request)), executor);
        try {
            WeatherAdviceResult result = future.get(timeoutSeconds, TimeUnit.SECONDS);
            if (result == null || result.days() == null || result.days().isEmpty()) {
                throw new ExternalServiceException("Нейросеть вернула пустой совет. Повтори позже");
            }
            return result;
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("Нейросеть не дала совет за {} сек. по поездке {}", timeoutSeconds, request.tripId());
            throw new ExternalServiceException("Нейросеть не ответила вовремя. Повтори позже");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ExternalServiceException external) throw external;
            if (cause instanceof AiResponseException ai) {
                throw new ExternalServiceException("Ответ нейросети не разобрать: " + ai.getMessage());
            }
            log.error("Ошибка AI при совете по погоде поездки {}", request.tripId(), cause);
            throw new ExternalServiceException("Нейросеть временно недоступна. Повтори позже");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExternalServiceException("Генерация совета прервана. Повтори позже");
        }
    }

    private WeatherAdviceResponse toResponse(Long tripId, WeatherAdvice stored) {
        Map<String, Object> root;
        try {
            root = jsonMapper.readValue(stored.getPayload(), new TypeReference<Map<String, Object>>() {});
        } catch (JacksonException e) {
            log.warn("Не удалось прочитать сохранённый совет поездки {}", tripId);
            return WeatherAdviceResponse.of(tripId, List.of(), null, stored.getGeneratedAt());
        }
        List<WeatherAdviceResponse.DayAdviceResponse> days = new ArrayList<>();
        Object daysRaw = root.get("days");
        if (daysRaw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    days.add(new WeatherAdviceResponse.DayAdviceResponse(
                            str(map.get("date")), str(map.get("verdict")), str(map.get("advice"))));
                }
            }
        }
        String general = str(root.get("general"));
        return WeatherAdviceResponse.of(tripId, days, general, stored.getGeneratedAt());
    }

    private String str(Object value) {
        return value == null ? null : value.toString();
    }
}
