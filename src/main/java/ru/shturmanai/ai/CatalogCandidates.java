package ru.shturmanai.ai;

import ru.shturmanai.integration.catalog.CatalogPlace;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

/** Снимок кандидатов одной задачи, полученный только от серверного клиента 2ГИС. */
public final class CatalogCandidates {
    public static final int MAX_CANDIDATES = 72;
    private static final Set<String> TYPES = Set.of("branch", "building", "poi", "sight");

    private CatalogCandidates() {}

    public static CatalogPlace normalize(CatalogPlace place) {
        if (place == null || place.externalId() == null || place.externalId().isBlank()
                || place.externalId().length() > 128 || !place.externalId().equals(place.externalId().trim())
                || place.externalId().chars().anyMatch(Character::isISOControl)
                || place.name() == null || place.name().isBlank()
                || place.type() == null || !TYPES.contains(place.type())
                || !coordinate(place.latitude(), 90) || !coordinate(place.longitude(), 180)) return null;
        BigDecimal rating = place.rating();
        if (rating != null && (rating.signum() < 0 || rating.compareTo(BigDecimal.valueOf(5)) > 0)) rating = null;
        List<String> rubrics = place.rubrics() == null ? List.of() : place.rubrics().stream()
                .filter(s -> s != null && !s.isBlank()).limit(12).map(s -> bound(s, 100)).toList();
        return new CatalogPlace(place.externalId(), bound(place.name(), 255), bound(place.address(), 500),
                place.latitude().setScale(6, RoundingMode.HALF_UP),
                place.longitude().setScale(6, RoundingMode.HALF_UP), rating,
                place.reviewsCount() == null ? null : Math.max(0, place.reviewsCount()),
                rubrics, List.of(), place.type(), place.openingHours());
    }

    private static boolean coordinate(BigDecimal value, int max) {
        return value != null && value.abs().compareTo(BigDecimal.valueOf(max)) <= 0;
    }

    private static String bound(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String s = value.trim();
        return s.length() <= max ? s : s.substring(0, max);
    }

    public static Map<String, CatalogPlace> index(List<CatalogPlace> candidates) {
        Map<String, CatalogPlace> index = new LinkedHashMap<>();
        for (CatalogPlace source : candidates) {
            CatalogPlace candidate = normalize(source);
            if (candidate != null) index.putIfAbsent(candidate.externalId(), candidate);
            if (index.size() >= MAX_CANDIDATES) break;
        }
        return index;
    }

    /** Никаких названий, координат, цен или неизвестных ID из ответа модели. */
    public static List<CatalogPlace> select(String raw, List<CatalogPlace> candidates, JsonMapper mapper) {
        if (raw == null || raw.length() > 16_384) throw invalid();
        Map<String, CatalogPlace> index = index(candidates);
        try {
            JsonNode root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(raw);
            if (root == null || !root.isObject() || root.size() != 1) throw invalid();
            JsonNode ids = root.path("placeIds");
            if (!ids.isArray() || ids.isEmpty() || ids.size() > index.size()) throw invalid();
            Set<String> seen = new HashSet<>();
            List<CatalogPlace> result = new ArrayList<>();
            for (JsonNode node : ids) {
                if (!node.isString()) throw invalid();
                String id = node.asString();
                if (!seen.add(id) || !index.containsKey(id)) throw invalid();
                result.add(index.get(id));
            }
            return List.copyOf(result);
        } catch (JacksonException e) {
            throw invalid();
        }
    }

    private static AiResponseException invalid() {
        return new AiResponseException("INVALID_CATALOG_SELECTION: ИИ вернул некорректный набор ID 2ГИС");
    }
}
