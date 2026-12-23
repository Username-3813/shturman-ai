package ru.shturmanai.integration.catalog;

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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Поиск мест и фотографий через Places API 2ГИС: https://catalog.api.2gis.com/3.0/items.
 * Тот же ключ DGIS_API_KEY, что обслуживает геокодер и MapGL-карту.
 *
 * Формат запроса (по официальной документации):
 * GET /3.0/items?q=кофе&location=37.630866,55.752256&radius=50000&fields=items.point,...&key=API_KEY
 * location передаётся в порядке [долгота, широта].
 *
 * Координаты в ответе парсятся толерантно: и объект {"lat":..., "lon":...} (актуальный
 * формат), и массив [долгота, широта] (старый формат).
 */
@Component
public class DgisCatalogClient {

    private static final Logger log = LoggerFactory.getLogger(DgisCatalogClient.class);
    private static final String BASE_URL = "https://catalog.api.2gis.com";
    private static final String FIELDS = "items.point,items.address_name,items.full_name,items.rating,"
            + "items.reviews_count,items.rubrics,items.photos,items.schedule,items.schedule_special";

    private final RestClient restClient;
    private final ProviderCallGate callGate;
    private final JsonMapper jsonMapper;
    private final String apiKey;
    private final int searchLimit;
    private final int photosLimit;
    private final int radiusMeters;
    private final Cache<String, List<CatalogPlace>> searchCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(30)).maximumSize(2_000).build();

    public DgisCatalogClient(JsonMapper jsonMapper,
                             @Value("${app.geocoder.dgis-api-key:}") String apiKey,
                             @Value("${app.places.search-limit:12}") int searchLimit,
                             @Value("${app.places.photos-limit:6}") int photosLimit,
                             @Value("${app.places.search-radius-meters:50000}") int radiusMeters,
                             @Value("${app.places.connect-timeout-seconds:5}") int connectTimeout,
                             @Value("${app.places.read-timeout-seconds:8}") int readTimeout, ProviderCallGate callGate) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Не задан DGIS_API_KEY. Получи ключ на dev.2gis.com (Places API 2ГИС).");
        }
        var factory = ProviderCallGate.requestFactory(connectTimeout, readTimeout);
        this.callGate = callGate;
        this.restClient = RestClient.builder().baseUrl(BASE_URL).requestFactory(factory).build();
        this.jsonMapper = jsonMapper;
        this.apiKey = apiKey;
        this.searchLimit = Math.max(1, Math.min(50, searchLimit));
        this.photosLimit = Math.max(1, Math.min(20, photosLimit));
        this.radiusMeters = Math.max(500, Math.min(200_000, radiusMeters));
        log.info("DgisCatalogClient инициализирован (лимит результатов {}, радиус {} м)", this.searchLimit, this.radiusMeters);
    }

    /**
     * Поиск мест вокруг точки (центр города или координаты точки маршрута).
     * Результаты кешируются 30 минут.
     */
    public List<CatalogPlace> search(String query, BigDecimal latitude, BigDecimal longitude) {
        String trimmed = query == null ? "" : query.trim();
        BigDecimal lat = latitude == null ? BigDecimal.ZERO : latitude;
        BigDecimal lon = longitude == null ? BigDecimal.ZERO : longitude;
        String key = norm(trimmed) + "|" + lat.toPlainString() + "|" + lon.toPlainString();
        List<CatalogPlace> cached = searchCache.getIfPresent(key);
        if (cached != null) return cached;
        String body = request(trimmed, lat, lon);
        List<CatalogPlace> result = parse(body);
        searchCache.put(key, result);
        return result;
    }

    /** Точный ID, один запрос через тот же лимитер и журнал расходов. */
    public java.util.Optional<CatalogPlace> byId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_:@.-]{1,128}"))
            throw new ru.shturmanai.exception.BadRequestException("Некорректный ID объекта 2ГИС");
        try {
            String body = callGate.execute(ProviderOperation.DGIS_PLACES, () -> restClient.get()
                    .uri(uri -> uri.path("/3.0/items/byid").queryParam("id", id)
                            .queryParam("fields", FIELDS).queryParam("locale", "ru_RU")
                            .queryParam("key", apiKey).build())
                    .retrieve().body(String.class));
            return parse(body).stream().filter(p -> id.equals(p.externalId())).findFirst();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) return java.util.Optional.empty();
            throw new ExternalServiceException("Поиск объекта 2ГИС временно недоступен");
        } catch (RestClientException e) {
            throw new ExternalServiceException("Поиск объекта 2ГИС временно недоступен");
        }
    }

    /**
     * Фотографии места по поисковому запросу: собирает фото первых найденных
     * объектов, убирает дубликаты и ограничивает список photosLimit.
     */
    public List<String> photos(String query, BigDecimal latitude, BigDecimal longitude) {
        List<CatalogPlace> found = search(query, latitude, longitude);
        Set<String> urls = new LinkedHashSet<>();
        for (CatalogPlace place : found) {
            urls.addAll(place.photos());
            if (urls.size() >= photosLimit) break;
        }
        return List.copyOf(urls).stream().limit(photosLimit).toList();
    }

    private String request(String query, BigDecimal lat, BigDecimal lon) {
        log.info("Поиск мест 2ГИС: «{}» вокруг {},{}", query, lat.toPlainString(), lon.toPlainString());
        try {
            return callGate.execute(ProviderOperation.DGIS_PLACES, () -> restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/3.0/items")
                            .queryParam("q", query)
                            // location = [долгота, широта] — по документации Places API
                            .queryParam("location", lon.toPlainString() + "," + lat.toPlainString())
                            .queryParam("radius", radiusMeters)
                            .queryParam("fields", FIELDS)
                            .queryParam("page_size", searchLimit)
                            .queryParam("lang", "ru")
                            .queryParam("key", apiKey)
                            .build())
                    .retrieve().body(String.class));
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            log.error("Places API 2ГИС вернул HTTP {}", status);
            if (status == 401 || status == 403) {
                throw new ExternalServiceException("Поиск мест 2ГИС отклонил ключ API");
            }
            throw new ExternalServiceException("Поиск мест временно недоступен");
        } catch (RestClientException e) {
            throw new ExternalServiceException("Поиск мест временно недоступен");
        }
    }

    // Видим в пакете для юнит-тестов парсинга
    List<CatalogPlace> parseForTest(String body) { return parse(body); }

    private List<CatalogPlace> parse(String body) {
        JsonNode items = parseItems(body);
        List<CatalogPlace> places = new ArrayList<>();
        for (JsonNode item : items) {
            CatalogPlace place = toPlace(item);
            if (place != null) places.add(place);
        }
        return places;
    }

    private JsonNode parseItems(String body) {
        try {
            JsonNode root = jsonMapper.readTree(body);
            JsonNode metaError = root.path("meta").path("error");
            if (!metaError.isMissingNode() && !metaError.isNull()) {
                String type = metaError.path("type").asString("").toLowerCase(Locale.ROOT);
                log.error("Places API 2ГИС вернул ошибку {}: {}", type, metaError.path("message").asString(""));
                if (type.contains("key") || type.contains("forbidden") || type.contains("auth")) {
                    throw new ExternalServiceException("Поиск мест 2ГИС отклонил ключ API. Проверь DGIS_API_KEY");
                }
                throw new ExternalServiceException("Поиск мест временно недоступен");
            }
            JsonNode items = root.path("result").path("items");
            if (!items.isArray() || items.isEmpty()) {
                return jsonMapper.missingNode();
            }
            return items;
        } catch (JacksonException e) {
            throw new ExternalServiceException("Поиск мест вернул неожиданный ответ");
        }
    }

    private CatalogPlace toPlace(JsonNode item) {
        String name = item.path("name").asString("");
        if (name.isBlank()) name = item.path("full_name").asString("");
        if (name.isBlank()) return null;
        BigDecimal lat = extractCoord(item.path("point"), "lat", 1);
        BigDecimal lon = extractCoord(item.path("point"), "lon", 0);
        if (lat == null || lon == null) return null;
        if (lat.compareTo(BigDecimal.valueOf(-90)) < 0 || lat.compareTo(BigDecimal.valueOf(90)) > 0
                || lon.compareTo(BigDecimal.valueOf(-180)) < 0 || lon.compareTo(BigDecimal.valueOf(180)) > 0) return null;

        BigDecimal rating = null;
        JsonNode ratingNode = item.path("rating");
        if (ratingNode.isNumber()) {
            rating = BigDecimal.valueOf(ratingNode.asDouble()).setScale(1, RoundingMode.HALF_UP);
        }
        Integer reviews = null;
        JsonNode reviewsNode = item.path("reviews_count");
        if (reviewsNode.isNumber()) reviews = reviewsNode.asInt();

        List<String> rubrics = new ArrayList<>();
        JsonNode rubricsNode = item.path("rubrics");
        if (rubricsNode.isArray()) {
            for (JsonNode r : rubricsNode) {
                String rubric = r.path("name").asString("");
                if (!rubric.isBlank()) rubrics.add(rubric);
            }
        }

        return new CatalogPlace(
                item.path("id").asString(null),
                name,
                blankToNull(item.path("address_name").asString("")),
                lat, lon, rating, reviews,
                List.copyOf(rubrics),
                extractPhotos(item.path("photos")),
                item.path("type").asString(null),
                CatalogOpeningHours.parse(item.path("schedule"), item.path("schedule_special")));
    }

    /** Толерантно: объект {"lat":..., "lon":...} или массив [долгота, широта]. */
    private BigDecimal extractCoord(JsonNode point, String field, int arrayIndex) {
        if (point == null || point.isMissingNode() || point.isNull()) return null;
        JsonNode node = point.isObject() ? point.path(field) : point.path(arrayIndex);
        if (node.isMissingNode() || node.isNull() || !node.isNumber()) return null;
        double value = node.asDouble();
        if (Double.isNaN(value) || Double.isInfinite(value)) return null;
        return BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP);
    }

    /**
     * Толерантный разбор фото: массив объектов с полем main_photo_url / photo_url /
     * url / href или массив строк-ссылок.
     */
    private List<String> extractPhotos(JsonNode photosNode) {
        if (!photosNode.isArray() || photosNode.isEmpty()) return List.of();
        List<String> urls = new ArrayList<>();
        for (JsonNode photo : photosNode) {
            String url = null;
            if (photo.isString()) {
                url = photo.asString();
            } else if (photo.isObject()) {
                for (String field : new String[]{"main_photo_url", "photo_url", "url", "href"}) {
                    JsonNode candidate = photo.path(field);
                    if (candidate.isString() && !candidate.asString().isBlank()) {
                        url = candidate.asString();
                        break;
                    }
                }
            }
            if (url != null && url.startsWith("http")) urls.add(url);
        }
        return List.copyOf(urls);
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }

    private static String norm(String v) { return v.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("\\s+", " "); }
}
