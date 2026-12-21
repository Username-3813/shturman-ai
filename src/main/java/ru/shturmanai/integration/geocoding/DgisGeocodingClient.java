package ru.shturmanai.integration.geocoding;

import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ExternalServiceException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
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
import java.util.Locale;

/**
 * Геокодер 2ГИС (Catalog API): https://catalog.api.2gis.com/3.0/items/geocode.
 * Один ключ DGIS_API_KEY обслуживает и геокодер, и MapGL-карту во фронтенде.
 * Координаты в ответе приходят в порядке [долгота, широта].
 */
@Component
public class DgisGeocodingClient implements GeocodingClient {

    private static final Logger log = LoggerFactory.getLogger(DgisGeocodingClient.class);
    private static final String BASE_URL = "https://catalog.api.2gis.com";

    private final RestClient restClient;
    private final ProviderCallGate callGate;
    private final JsonMapper jsonMapper;
    private final String apiKey;
    private final Cache<String, GeocodeResult> cityCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(24)).maximumSize(1_000).build();
    private final Cache<String, GeocodeResult> addressCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(1)).maximumSize(5_000).build();

    public DgisGeocodingClient(JsonMapper jsonMapper,
                               @Value("${app.geocoder.dgis-api-key:}") String apiKey,
                               @Value("${app.geocoder.connect-timeout-seconds:3}") int connectTimeout,
                               @Value("${app.geocoder.read-timeout-seconds:5}") int readTimeout, ProviderCallGate callGate) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Не задан DGIS_API_KEY. Получи ключ на dev.2gis.com (API 2ГИС).");
        }
        var factory = ProviderCallGate.requestFactory(connectTimeout, readTimeout);
        this.callGate = callGate;
        this.restClient = RestClient.builder().baseUrl(BASE_URL).requestFactory(factory).build();
        this.jsonMapper = jsonMapper;
        this.apiKey = apiKey;
        log.info("DgisGeocodingClient инициализирован");
    }

    @Override
    public GeocodeResult geocode(String city) {
        if (city == null || city.isBlank()) throw new BusinessRuleException("Город не указан");
        String trimmed = city.trim();
        String key = norm(trimmed);
        GeocodeResult cached = cityCache.getIfPresent(key);
        if (cached != null) return cached;
        String body = request(trimmed);
        GeocodeResult result = parseCity(body, trimmed);
        cityCache.put(key, result);
        return result;
    }

    @Override
    public GeocodeResult geocodeAddress(String address) {
        if (address == null || address.isBlank()) return null;
        String trimmed = address.trim();
        String key = norm(trimmed);
        GeocodeResult cached = addressCache.getIfPresent(key);
        if (cached != null) return cached;
        try {
            String body = request(trimmed);
            GeocodeResult result = parseAddress(body, trimmed);
            if (result != null) addressCache.put(key, result);
            return result;
        } catch (Exception e) {
            log.warn("Не удалось геокодировать адрес '{}': {}", trimmed, e.getMessage());
            return null;
        }
    }

    private String request(String query) {
        log.info("Запрос к геокодеру 2ГИС: {}", query);
        try {
            return callGate.execute(ProviderOperation.DGIS_GEOCODER, () -> restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/3.0/items/geocode")
                            .queryParam("q", query)
                            .queryParam("fields", "items.point,items.full_address_name")
                            .queryParam("lang", "ru")
                            .queryParam("key", apiKey)
                            .build())
                    .retrieve().body(String.class));
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            log.error("Геокодер 2ГИС вернул HTTP {}", status);
            if (status == 401 || status == 403) {
                throw new ExternalServiceException("Геокодер 2ГИС отклонил ключ API");
            }
            throw new ExternalServiceException("Сервис определения города временно недоступен");
        } catch (RestClientException e) {
            throw new ExternalServiceException("Сервис определения города временно недоступен");
        }
    }

    // Видимы в пакете для юнит-тестов парсинга
    GeocodeResult parseCityForTest(String body, String city) { return parseCity(body, city); }
    GeocodeResult parseAddressForTest(String body, String address) { return parseAddress(body, address); }

    private GeocodeResult parseCity(String body, String city) {
        JsonNode items = parseItems(body);
        GeocodeResult cityResult = null, admDiv = null, fallback = null;
        for (JsonNode item : items) {
            if (!isRussia(item)) continue;
            GeocodeResult r = toResult(item);
            if (r == null) continue;
            String type = item.path("type").asString("");
            String regionType = item.path("region_type").asString("");
            if ("city".equals(regionType)) {
                if (cityResult == null) cityResult = r;
            } else if ("settlement".equals(regionType) || "province".equals(regionType) || "adm_div".equals(type)) {
                if (admDiv == null) admDiv = r;
            } else if (fallback == null) {
                fallback = r;
            }
        }
        GeocodeResult result = cityResult != null ? cityResult : (admDiv != null ? admDiv : fallback);
        if (result == null) {
            throw new BusinessRuleException(items.isEmpty()
                    ? "Город не найден: " + city
                    : "Город не найден в России: " + city);
        }
        return result;
    }

    private GeocodeResult parseAddress(String body, String address) {
        JsonNode items = parseItems(body);
        for (JsonNode item : items) {
            GeocodeResult r = toResult(item);
            if (r != null) return r;
        }
        return null;
    }

    private JsonNode parseItems(String body) {
        try {
            JsonNode root = jsonMapper.readTree(body);
            JsonNode metaError = root.path("meta").path("error");
            if (!metaError.isMissingNode() && !metaError.isNull()) {
                String type = metaError.path("type").asString("").toLowerCase(Locale.ROOT);
                log.error("Геокодер 2ГИС вернул ошибку {}: {}", type, metaError.path("message").asString(""));
                if (type.contains("key") || type.contains("forbidden") || type.contains("auth")) {
                    throw new ExternalServiceException("Геокодер 2ГИС отклонил ключ API. Проверь DGIS_API_KEY");
                }
                throw new ExternalServiceException("Сервис определения города временно недоступен");
            }
            JsonNode items = root.path("result").path("items");
            if (!items.isArray() || items.isEmpty()) {
                if (root.path("result").isMissingNode()) {
                    log.warn("Геокодер 2ГИС вернул пустой результат");
                }
                return jsonMapper.missingNode();
            }
            return items;
        } catch (JacksonException e) {
            throw new ExternalServiceException("Сервис определения города вернул неожиданный ответ");
        }
    }

    private boolean isRussia(JsonNode item) {
        String chain = nameChain(item);
        return chain.contains("Россия");
    }

    private String nameChain(JsonNode item) {
        String full = item.path("full_name").asString("");
        if (full.isBlank()) full = item.path("full_address_name").asString("");
        if (full.isBlank()) full = item.path("address_name").asString("");
        if (full.isBlank()) full = item.path("name").asString("");
        return full;
    }

    private GeocodeResult toResult(JsonNode item) {
        JsonNode point = item.path("point");
        BigDecimal lat, lon;
        if (point.isObject()) {
            // Актуальный формат API: "point": {"lat": 55.770784, "lon": 37.609256}
            lat = parseCoord(point.path("lat"));
            lon = parseCoord(point.path("lon"));
        } else if (point.isArray() && point.size() == 2) {
            // Старый формат: "point": [долгота, широта]
            lon = parseCoord(point.path(0));
            lat = parseCoord(point.path(1));
        } else {
            return null;
        }
        if (lat == null || lon == null) return null;
        String name = item.path("name").asString("");
        if (name.isBlank()) name = item.path("full_name").asString("");
        if (name.isBlank()) return null;
        if (lat.compareTo(BigDecimal.valueOf(-90)) < 0 || lat.compareTo(BigDecimal.valueOf(90)) > 0
                || lon.compareTo(BigDecimal.valueOf(-180)) < 0 || lon.compareTo(BigDecimal.valueOf(180)) > 0) return null;
        String tz = RussiaTimezoneResolver.resolve(lat.doubleValue(), lon.doubleValue());
        return new GeocodeResult(name, lat, lon, tz);
    }

    private BigDecimal parseCoord(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return null;
        try {
            double value = node.asDouble();
            if (Double.isNaN(value) || Double.isInfinite(value)) return null;
            return BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String norm(String v) { return v.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("\\s+", " "); }
}
