package ru.shturmanai.integration.weather;

import ru.shturmanai.exception.ExternalServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import ru.shturmanai.service.provider.ProviderCallGate;
import ru.shturmanai.service.provider.ProviderOperation;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Клиент бесплатного сервиса погоды Open-Meteo (https://open-meteo.com).
 * Не требует ключа API и регистрации; прогноз до 16 дней вперёд для некоммерческого использования.
 * Использует стандартные WMO-коды погоды (weather_code) — они же хранятся в таблице day_weather.
 */
@Component
public class OpenMeteoWeatherClient implements WeatherClient {

    private static final Logger log = LoggerFactory.getLogger(OpenMeteoWeatherClient.class);
    private static final String BASE_URL = "https://api.open-meteo.com";
    private static final int MAX_FORECAST_DAYS = 16;

    private static final Map<Integer, String> WMO_DESCRIPTIONS = Map.ofEntries(
            Map.entry(0, "Ясно"),
            Map.entry(1, "Преимущественно ясно"),
            Map.entry(2, "Переменная облачность"),
            Map.entry(3, "Облачно"),
            Map.entry(45, "Туман"),
            Map.entry(48, "Изморозь"),
            Map.entry(51, "Лёгкая морось"),
            Map.entry(53, "Морось"),
            Map.entry(55, "Сильная морось"),
            Map.entry(56, "Лёгкая ледяная морось"),
            Map.entry(57, "Сильная ледяная морось"),
            Map.entry(61, "Небольшой дождь"),
            Map.entry(63, "Дождь"),
            Map.entry(65, "Сильный дождь"),
            Map.entry(66, "Лёгкий ледяной дождь"),
            Map.entry(67, "Сильный ледяной дождь"),
            Map.entry(71, "Небольшой снег"),
            Map.entry(73, "Снег"),
            Map.entry(75, "Сильный снегопад"),
            Map.entry(77, "Снежные зёрна"),
            Map.entry(80, "Небольшой ливень"),
            Map.entry(81, "Ливень"),
            Map.entry(82, "Сильный ливень"),
            Map.entry(85, "Небольшой снегопад"),
            Map.entry(86, "Сильный снегопад"),
            Map.entry(95, "Гроза"),
            Map.entry(96, "Гроза с градом"),
            Map.entry(99, "Сильная гроза с градом")
    );

    private final RestClient restClient;
    private final ProviderCallGate callGate;
    private final JsonMapper jsonMapper;

    public OpenMeteoWeatherClient(JsonMapper jsonMapper,
                                  @Value("${app.weather.connect-timeout-seconds:3}") int connectTimeout,
                                  @Value("${app.weather.read-timeout-seconds:5}") int readTimeout, ProviderCallGate callGate) {
        var factory = ProviderCallGate.requestFactory(connectTimeout, readTimeout);
        this.callGate = callGate;
        this.restClient = RestClient.builder().baseUrl(BASE_URL).requestFactory(factory).build();
        this.jsonMapper = jsonMapper;
        log.info("OpenMeteoWeatherClient инициализирован (без API-ключа)");
    }

    @Override
    public WeatherForecast getForecast(BigDecimal latitude, BigDecimal longitude,
                                        LocalDate startDate, LocalDate endDate) {
        return getForecastInternal(latitude, longitude, startDate, endDate, "auto", LocalDate.now());
    }

    @Override
    public WeatherForecast getLocalForecast(BigDecimal latitude, BigDecimal longitude,
                                            LocalDate startDate, LocalDate endDate, String timezone) {
        var zone = java.time.ZoneId.of(timezone);
        return getForecastInternal(latitude, longitude, startDate, endDate, zone.getId(), LocalDate.now(zone));
    }

    private WeatherForecast getForecastInternal(BigDecimal latitude, BigDecimal longitude,
                                                LocalDate startDate, LocalDate endDate, String timezone, LocalDate today) {
        if (startDate == null || endDate == null || endDate.isBefore(startDate)) return null;
        if (endDate.isBefore(today)) return null;

        LocalDate lastAvailable = today.plusDays(MAX_FORECAST_DAYS - 1);
        if (startDate.isAfter(lastAvailable)) {
            log.debug("Open-Meteo: дата начала {} дальше {} дней", startDate, MAX_FORECAST_DAYS);
            return null;
        }

        LocalDate effectiveStart = startDate.isBefore(today) ? today : startDate;
        LocalDate effectiveEnd = endDate.isAfter(lastAvailable) ? lastAvailable : endDate;

        String body = request(latitude, longitude, effectiveStart, effectiveEnd, timezone);
        return parse(body, effectiveStart, effectiveEnd);
    }

    private String request(BigDecimal lat, BigDecimal lon, LocalDate start, LocalDate end, String timezone) {
        log.info("Open-Meteo: lat={}, lon={}, {} .. {}", lat, lon, start, end);
        try {
            return callGate.execute(ProviderOperation.WEATHER_FORECAST, () -> restClient.get()
                    .uri(uriBuilder -> {
                        if (!"auto".equals(timezone))
                            uriBuilder.queryParam("hourly", "temperature_2m,precipitation,precipitation_probability,wind_speed_10m,weather_code");
                        return uriBuilder.path("/v1/forecast")
                            .queryParam("latitude", lat.setScale(4, RoundingMode.HALF_UP))
                            .queryParam("longitude", lon.setScale(4, RoundingMode.HALF_UP))
                            .queryParam("daily", "temperature_2m_max,temperature_2m_min,precipitation_sum,"
                                    + "precipitation_probability_max,wind_speed_10m_max,weather_code")
                            .queryParam("timezone", timezone)
                            .queryParam("start_date", start.toString())
                            .queryParam("end_date", end.toString())
                            .build(); })
                    .retrieve()
                    .body(String.class));
        } catch (RestClientResponseException e) {
            log.error("Open-Meteo вернул HTTP {}", e.getStatusCode().value());
            throw new ExternalServiceException("Сервис погоды временно недоступен");
        } catch (RestClientException e) {
            log.error("Open-Meteo недоступен: {}", e.getClass().getSimpleName());
            throw new ExternalServiceException("Сервис погоды временно недоступен");
        }
    }

    WeatherForecast parse(String body, LocalDate startDate, LocalDate endDate) {
        JsonNode root;
        try {
            root = jsonMapper.readTree(body);
        } catch (JacksonException e) {
            throw new ExternalServiceException("Сервис погоды вернул неожиданный ответ");
        }

        if (root.path("error").asBoolean(false)) {
            log.error("Open-Meteo вернул ошибку: {}", root.path("reason").asString(""));
            throw new ExternalServiceException("Сервис погоды временно недоступен");
        }

        JsonNode daily = root.path("daily");
        JsonNode times = daily.path("time");
        if (!times.isArray() || times.isEmpty()) {
            return new WeatherForecast("Open-Meteo", startDate, endDate, List.of(), root.path("timezone").asString(null), parseHours(root.path("hourly"), startDate, endDate));
        }

        JsonNode tempMin = daily.path("temperature_2m_min");
        JsonNode tempMax = daily.path("temperature_2m_max");
        JsonNode precipSum = daily.path("precipitation_sum");
        JsonNode precipProb = daily.path("precipitation_probability_max");
        JsonNode windMax = daily.path("wind_speed_10m_max");
        JsonNode codes = daily.path("weather_code");

        List<WeatherForecast.DayForecast> days = new ArrayList<>();
        for (int i = 0; i < times.size(); i++) {
            LocalDate date = LocalDate.parse(times.path(i).asString());
            if (date.isBefore(startDate) || date.isAfter(endDate)) continue;
            Integer code = readInt(codes, i);
            days.add(new WeatherForecast.DayForecast(
                    date,
                    readDecimal(tempMin, i),
                    readDecimal(tempMax, i),
                    readDecimal(precipSum, i),
                    readInt(precipProb, i),
                    readDecimal(windMax, i),
                    code,
                    describe(code)
            ));
        }
        return new WeatherForecast("Open-Meteo", startDate, endDate, days, root.path("timezone").asString(null), parseHours(root.path("hourly"), startDate, endDate));
    }

    private List<WeatherForecast.HourForecast> parseHours(JsonNode hourly, LocalDate start, LocalDate end) {
        var times = hourly.path("time");
        if (!times.isArray() || times.size() > 400) return List.of();
        var result = new java.util.LinkedHashMap<java.time.LocalDateTime, WeatherForecast.HourForecast>();
        for (int i = 0; i < times.size(); i++) {
            java.time.LocalDateTime time;
            try { time = java.time.LocalDateTime.parse(times.path(i).asString()); }
            catch (RuntimeException e) { continue; }
            if (time.getMinute() != 0 || time.getSecond() != 0 || time.getNano() != 0
                    || time.toLocalDate().isBefore(start) || time.toLocalDate().isAfter(end)) continue;
            var hour = new WeatherForecast.HourForecast(time, readDecimal(hourly.path("temperature_2m"), i),
                    readDecimal(hourly.path("precipitation"), i), readInt(hourly.path("precipitation_probability"), i),
                    readDecimal(hourly.path("wind_speed_10m"), i), readInt(hourly.path("weather_code"), i));
            // Дубликат часа (например, переход летнего времени) не считаем однозначным прогнозом.
            if (result.putIfAbsent(time, hour) != null) return List.of();
        }
        return List.copyOf(result.values());
    }

    private String describe(Integer code) {
        if (code == null) return "Погода неизвестна";
        return WMO_DESCRIPTIONS.getOrDefault(code, "Переменная облачность");
    }

    private BigDecimal readDecimal(JsonNode array, int index) {
        JsonNode node = array.path(index);
        if (!node.isNumber() || !Double.isFinite(node.asDouble())) return null;
        return BigDecimal.valueOf(node.asDouble()).setScale(1, RoundingMode.HALF_UP);
    }

    private Integer readInt(JsonNode array, int index) {
        JsonNode node = array.path(index);
        if (!node.isIntegralNumber()) return null;
        return node.asInt();
    }
}
