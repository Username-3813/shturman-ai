package ru.shturmanai.ai;

import org.springframework.stereotype.Component;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.entity.SelectionMode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Детерминированное расписание для подтверждённых кандидатов в режимах AI и SERVER_RULES.
 *
 * Реализует правила:
 * <ul>
 *   <li>0.4 — взвешенная сумма нормированных признаков: интересы 30%, рейтинг 15%,
 *       отзывы 10%, близость 15%, бюджет 10%, группа 10%, разнообразие 5%, сезон 5%;
 *       сглаживание рейтинга (n×r + k×m)/(n + k), k = 5; объект без рейтинга
 *       остаётся кандидатом (V5-04);</li>
 *   <li>ГТ-048 — при равенстве: непокрытый интерес, рейтинг, ID по возрастанию;
 *       отсутствие рейтинга не исключает объект;</li>
 *   <li>ГТ-049 — длительности по рубрикам: музей 90, памятник 30, парк 60,
 *       кафе 60, зоопарк 120, прочее 45;</li>
 *   <li>ГТ-050 — темп: предел точек, буфер, предел переезда;</li>
 *   <li>ГТ-052 — резервное время переезда по гаверсинусу: walk 2 км → 39 минут
 *       (коэффициент 1,3, скорость 4 км/ч); оценка помечается ESTIMATE;</li>
 *   <li>ГТ-065 — цены без источника остаются неизвестными: стоимость не
 *       придумывается.</li>
 * </ul>
 * Результат формируется сервером и проходит строгую валидацию по снимку каталога.
 */
@Component
public class ServerRulesRouteBuilder {

    /** День окна планирования: 09:00…21:00 (ФТ-039, ГТ-050). */
    public static final LocalTime DAY_START = LocalTime.of(9, 0);
    public static final LocalTime DAY_END = LocalTime.of(21, 0);

    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final double WALK_SPEED_KMH = 4.0;
    private static final double CITY_SPEED_KMH = 20.0;
    private static final double DETOUR_COEFF = 1.3;
    private static final int SMOOTHING_K = 5;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    // Веса 0.4 (стартовые значения; калибровка по ТЗ 0.4)
    private static final double W_INTERESTS = 0.30;
    private static final double W_RATING = 0.15;
    private static final double W_REVIEWS = 0.10;
    private static final double W_PROXIMITY = 0.15;
    private static final double W_BUDGET = 0.10;
    private static final double W_GROUP = 0.10;
    private static final double W_DIVERSITY = 0.05;
    private static final double W_SEASON = 0.05;

    /** Внутренний кандидат с рассчитанным весом. */
    public record ScoredPlace(CatalogPlace place, double score, int interestMatches) {
    }

    public String build(RouteGenerationRequest request, List<CatalogPlace> candidates) {
        return build(request, candidates, SelectionMode.SERVER_RULES);
    }

    public String build(RouteGenerationRequest request, List<CatalogPlace> candidates, SelectionMode mode) {
        long days = ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
        if (days < 1 || days > 14) throw new AiResponseException("INVALID_TRIP_DATES");
        PacePolicy policy = policy(request);
        List<ScoredPlace> pool = new ArrayList<>(rank(
                List.copyOf(CatalogCandidates.index(candidates).values()), request));

        var required = new java.util.HashSet<>(request.constraints().requiredIds());
        var available = pool.stream().map(p -> p.place().externalId()).collect(java.util.stream.Collectors.toSet());
        if (!available.containsAll(required)) throw new AiResponseException("REQUIRED_PLACE_NOT_FOUND: обязательное место недоступно");
        StringBuilder daysJson = new StringBuilder();
        List<String> warnings = new ArrayList<>();
        if (mode == SelectionMode.SERVER_RULES)
            warnings.add("AI_FALLBACK: маршрут построен серверным отбором без нейросети");
        warnings.add("COST_UNKNOWN: цены посещений и переездов не подтверждены");
        warnings.add("TIME_ESTIMATED: длительность и время переездов оценены, точные транспортные маршруты не проверены");

        for (int dayIndex = 0; dayIndex < days; dayIndex++) {
            LocalDate date = request.startDate().plusDays(dayIndex);
            int target = Math.min(policy.maxPointsPerDay(), Math.max(required.size(),
                    (int) Math.ceil((double) pool.size() / (days - dayIndex))));
            List<PlannedPoint> planned = planDay(pool, policy, request, target, date, required);
            for (PlannedPoint point : planned) {
                required.remove(point.place().externalId());
                if (!CatalogOpeningHours.known(point.place().openingHours(), date))
                    warnings.add("OPENING_HOURS_UNKNOWN: " + date + ", " + point.place().externalId());
            }
            if (planned.size() < minimumPoints(request)) {
                warnings.add("FEW_PLACES: в дне " + date + " меньше " + minimumPoints(request)
                        + " мест (" + planned.size() + ")");
            }
            if (planned.isEmpty()) warnings.add("DAY_NOT_BUILT: день " + date + " оставлен свободным");
            if (dayIndex > 0) daysJson.append(',');
            appendDay(daysJson, date, planned, mode);
        }

        if (!required.isEmpty()) throw new AiResponseException("REQUIRED_PLACE_NOT_SCHEDULED: обязательные места не помещаются в маршрут");
        return "{\"days\":[" + daysJson + "],\"warnings\":"
                + toJsonArray(warnings) + "}";
    }

    public static PacePolicy policy(RouteGenerationRequest request) {
        return request.preferences() != null && request.preferences().pacePolicy() != null
                ? request.preferences().pacePolicy()
                : PacePolicy.of(request.preferences() == null ? Pace.MODERATE : request.preferences().pace(),
                        null, null);
    }

    public static int minimumPoints(RouteGenerationRequest request) {
        Pace pace = request.preferences() == null ? Pace.MODERATE : request.preferences().normalizedPace();
        int minimum = switch (pace) {
            case SLOW -> 3;
            case INTENSE -> 7;
            case INDIVIDUAL -> 1;
            default -> 5;
        };
        return Math.min(minimum, policy(request).maxPointsPerDay());
    }

    /** Ранжирование кандидатов по взвешенной сумме признаков (0.4, ГТ-048). */
    public List<ScoredPlace> rank(List<CatalogPlace> candidates, RouteGenerationRequest request) {
        List<String> interests = request.interests() == null ? List.of() : request.interests();
        double maxReviews = candidates.stream()
                .map(CatalogPlace::reviewsCount)
                .filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue)
                .max().orElse(0);
        double maxDistance = candidates.stream()
                .mapToDouble(p -> haversineKm(request.latitude(), request.longitude(), p.latitude(), p.longitude()))
                .max().orElse(1.0);

        double meanRating = candidates.stream().filter(p -> p.rating() != null)
                .mapToDouble(p -> p.rating().doubleValue()).average().orElse(2.5);
        List<ScoredPlace> scored = new ArrayList<>();
        for (CatalogPlace place : candidates) {
            int matches = interestMatches(place, interests);
            double interestsScore = interests.isEmpty() ? 0.5
                    : Math.min(1.0, (double) matches / Math.max(1, Math.min(3, interests.size())));
            double ratingScore = smoothRating(place, meanRating);
            double reviewsScore = place.reviewsCount() == null || maxReviews == 0
                    ? 0.0
                    : Math.min(1.0, Math.max(0, place.reviewsCount()) / maxReviews);
            double distanceKm = haversineKm(request.latitude(), request.longitude(), place.latitude(), place.longitude());
            double proximityScore = maxDistance == 0 ? 1.0 : 1.0 - (distanceKm / maxDistance);
            double budgetScore = 0.5;   // цены у каталога нет: нейтральная оценка (0.4)
            double groupScore = request.groupInterests().score(place.name(),place.rubrics()); // только мягкое влияние голосов
            double diversityScore = 1.0;
            double seasonScore = 0.5;   // сезон: нейтральная оценка

            double total = W_INTERESTS * interestsScore
                    + W_RATING * ratingScore
                    + W_REVIEWS * reviewsScore
                    + W_PROXIMITY * proximityScore
                    + W_BUDGET * budgetScore
                    + W_GROUP * groupScore
                    + W_DIVERSITY * diversityScore
                    + W_SEASON * seasonScore;
            scored.add(new ScoredPlace(place, total, matches));
        }

        // ГТ-048: при равенстве — больший доступный рейтинг, затем ID по возрастанию
        Comparator<ScoredPlace> byRank = Comparator
                .comparingDouble(ScoredPlace::score).reversed()
                .thenComparing(s -> s.interestMatches(), Comparator.reverseOrder())
                .thenComparing(s -> s.place().rating() == null ? BigDecimal.ZERO : s.place().rating(),
                        Comparator.reverseOrder())
                .thenComparing(s -> s.place().externalId() == null ? "" : s.place().externalId());
        scored.sort(byRank);
        return scored;
    }

    /** Сглаживание рейтинга: (n×r + k×m)/(n + k), m = средняя по набору (0.4). */
    private double smoothRating(CatalogPlace place, double meanRating) {
        if (place.rating() == null) return 0.5;
        double n = place.reviewsCount() == null ? 0 : Math.max(0, place.reviewsCount());
        return Math.max(0, Math.min(1.0, (n * place.rating().doubleValue() + SMOOTHING_K * meanRating) / (n + SMOOTHING_K) / 5.0));
    }

    private int interestMatches(CatalogPlace place, List<String> interests) {
        if (interests.isEmpty()) return 0;
        String haystack = normalize(place.name() + " " + String.join(" ", place.rubrics()));
        int matches = 0;
        for (String interest : interests) {
            String key = normalize(interest);
            if (key.isEmpty()) continue;
            // частичное совпадение: «история» соответствует «исторический»
            String stem = key.length() > 5 ? key.substring(0, key.length() - 2) : key;
            if (haystack.contains(key) || (stem.length() >= 4 && haystack.contains(stem))) {
                matches++;
            }
        }
        return matches;
    }

    /** Время считаем в минутах от полуночи: переход через полночь невозможен. */
    private List<PlannedPoint> planDay(List<ScoredPlace> pool, PacePolicy policy,
                                       RouteGenerationRequest request, int target, LocalDate date, java.util.Set<String> required) {
        List<PlannedPoint> result = new ArrayList<>();
        int cursor = request.constraints().start(date, request.startDate());
        int dayEnd = request.constraints().end(date, request.endDate());
        BigDecimal prevLat = request.latitude();
        BigDecimal prevLon = request.longitude();
        double walkingKm = 0;
        RoutePreferences prefs = request.preferences();

        while (result.size() < target && !pool.isEmpty()) {
            ScoredPlace chosen = null;
            TransportEstimate chosenTransport = null;
            double chosenDistance = Double.POSITIVE_INFINITY;
            int chosenStart = 0;
            int chosenEnd = 0;
            double chosenWalkKm = 0;
            int feasible = 0;
            // Приоритет обязательным местам; обычные кандидаты не занимают их слоты.
            var ordered = new ArrayList<>(pool);
            ordered.sort(Comparator.comparing(p -> !required.contains(p.place().externalId())));
            for (ScoredPlace candidate : ordered) {
                double distance = haversineKm(prevLat, prevLon, candidate.place().latitude(), candidate.place().longitude());
                TransportEstimate transport = preferredTransport(distance, prefs);
                if (transport.minutes() > policy.maxTransferMinutes()) continue;
                double walkKm = transport.mode().equals("WALK") ? distance * DETOUR_COEFF : 0;
                if (prefs != null && prefs.maxDailyWalkingKm() > 0
                        && walkingKm + walkKm > prefs.maxDailyWalkingKm()) continue;
                int start = cursor + transport.minutes() + (result.isEmpty() ? 0 : policy.bufferMinutes());
                int duration = durationOf(candidate.place());
                start = CatalogOpeningHours.earliest(candidate.place().openingHours(), date, start, duration, dayEnd);
                if (start < 0) continue;
                int end = start + duration;
                // Ближайший из первых 12 допустимых по весу; недопустимые остаются на другой день.
                boolean mandatory = required.contains(candidate.place().externalId());
                boolean chosenMandatory = chosen != null && required.contains(chosen.place().externalId());
                if (chosen == null || (mandatory && !chosenMandatory)
                        || (mandatory == chosenMandatory && distance < chosenDistance)) {
                    chosen = candidate;
                    chosenTransport = transport;
                    chosenDistance = distance;
                    chosenStart = start;
                    chosenEnd = end;
                    chosenWalkKm = walkKm;
                }
                if (++feasible >= 12) break;
            }
            if (chosen == null) break;
            result.add(new PlannedPoint(chosen.place(), LocalTime.ofSecondOfDay(chosenStart * 60L),
                    LocalTime.ofSecondOfDay(chosenEnd * 60L), chosenEnd - chosenStart, chosenTransport));
            cursor = chosenEnd;
            walkingKm += chosenWalkKm;
            prevLat = chosen.place().latitude();
            prevLon = chosen.place().longitude();
            pool.remove(chosen);
        }
        return result;
    }

    public TransportEstimate preferredTransport(double km, RoutePreferences prefs) {
        int walk = Math.max(1, (int) Math.ceil(60 * km * DETOUR_COEFF / WALK_SPEED_KMH));
        int city = Math.max(1, (int) Math.ceil(60 * km * DETOUR_COEFF / CITY_SPEED_KMH));
        String preference = prefs == null || prefs.transportPreference() == null ? "COMBINED" : prefs.transportPreference();
        return switch (preference) {
            case "WALK" -> new TransportEstimate("WALK", walk, true);
            case "PUBLIC_TRANSPORT" -> new TransportEstimate("OTHER", city, true);
            case "TAXI" -> new TransportEstimate("TAXI", city, true);
            case "CARSHARING" -> new TransportEstimate("CAR", city, true);
            default -> km <= 1.2 && walk <= 30
                    ? new TransportEstimate("WALK", walk, true)
                    : new TransportEstimate("OTHER", city, true);
        };
    }

    /** Длительность посещения по рубрикам (ГТ-049): первая подходящая запись справочника. */
    public int durationOf(CatalogPlace place) {
        String haystack = normalize(String.join(" ", place.rubrics()) + " " + normalize(place.name()));
        if (haystack.contains("музей") || haystack.contains("выставк")) return 90;
        if (haystack.contains("памятник") || haystack.contains("смотров")) return 30;
        // «Зоопарк» проверяется раньше «парка»: слово «Зоопарки» содержит «парк»
        if (haystack.contains("зоопарк") || haystack.contains("парк развлеч")
                || haystack.contains("аттракцион") || haystack.contains("аквапарк")) return 120;
        if (haystack.contains("парк") || haystack.contains("набережн") || haystack.contains("сквер")) return 60;
        if (haystack.contains("кафе") || haystack.contains("ресторан") || haystack.contains("кофе")) return 60;
        return 45; // прочее или нет рубрики
    }

    /** Тип точки по рубрикам (контракт ИИ: ATTRACTION, EVENT, FOOD, WALK, SHOPPING, CUSTOM). */
    public String typeOf(CatalogPlace place) {
        String haystack = normalize(String.join(" ", place.rubrics()) + " " + normalize(place.name()));
        if (haystack.contains("кафе") || haystack.contains("ресторан") || haystack.contains("кофе")) return "FOOD";
        if (haystack.contains("парк") || haystack.contains("набережн") || haystack.contains("сквер")) return "WALK";
        if (haystack.contains("магазин") || haystack.contains("рынок") || haystack.contains("торговый")) return "SHOPPING";
        if (haystack.contains("театр") || haystack.contains("концерт") || haystack.contains("кино")) return "EVENT";
        return "ATTRACTION";
    }

    /**
     * Резервная оценка времени переезда по гаверсинусу (ГТ-052).
     * Тест ходьбы: 2 км, коэффициент 1,3, скорость 4 км/ч → 39 минут.
     */
    public TransportEstimate estimateTransport(BigDecimal fromLat, BigDecimal fromLon,
                                               BigDecimal toLat, BigDecimal toLon) {
        return preferredTransport(haversineKm(fromLat, fromLon, toLat, toLon), null);
    }

    public record TransportEstimate(String mode, int minutes, boolean estimate) {
    }

    /** Расстояние по прямой: гаверсинус, радиус Земли 6371 км (ГТ-052). */
    public double haversineKm(BigDecimal lat1, BigDecimal lon1, BigDecimal lat2, BigDecimal lon2) {
        if (lat1 == null || lon1 == null || lat2 == null || lon2 == null) return 0.0;
        double dLat = Math.toRadians(lat2.doubleValue() - lat1.doubleValue());
        double dLon = Math.toRadians(lon2.doubleValue() - lon1.doubleValue());
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1.doubleValue()))
                * Math.cos(Math.toRadians(lat2.doubleValue()))
                * Math.pow(Math.sin(dLon / 2), 2);
        return EARTH_RADIUS_KM * 2 * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    // ------------------------------------------------------------------
    // Формирование JSON серверного плана
    // ------------------------------------------------------------------

    private void appendDay(StringBuilder sb, LocalDate date, List<PlannedPoint> planned,
                           SelectionMode mode) {
        sb.append("{\"date\":\"").append(date).append("\",");
        sb.append("\"title\":\"День ").append(date).append("\",");
        sb.append("\"summary\":").append(quote(planned.isEmpty()
                ? "Свободное время: нет подходящих подтверждённых мест"
                : "Расписание составлено сервером по каталогу 2ГИС")).append(',');
        sb.append("\"points\":[");
        for (int i = 0; i < planned.size(); i++) {
            if (i > 0) sb.append(',');
            PlannedPoint point = planned.get(i);
            sb.append("{\"dgisId\":").append(quote(point.place().externalId()));
            sb.append(",\"name\":").append(quote(point.place().name()));
            sb.append(",\"type\":\"").append(typeOf(point.place())).append('"');
            if (point.place().address() != null) {
                sb.append(",\"address\":").append(quote(point.place().address()));
            }
            sb.append(",\"latitude\":").append(point.place().latitude());
            sb.append(",\"longitude\":").append(point.place().longitude());
            sb.append(",\"startTime\":\"").append(point.start()).append('"');
            sb.append(",\"endTime\":\"").append(point.end()).append('"');
            sb.append(",\"durationMinutes\":").append(point.duration());
            // ГТ-065: цены без источника остаются неизвестными — стоимость не указываем
            sb.append(",\"description\":").append(quote(mode == SelectionMode.AI
                    ? "Выбрано ИИ из каталога 2ГИС, расписание составлено сервером"
                    : "Выбрано сервером из каталога 2ГИС"));
            if (i > 0) {
                TransportEstimate t = point.transport();
                sb.append(",\"transportFromPrevious\":{\"mode\":\"").append(t.mode())
                        .append("\",\"minutes\":").append(t.minutes())
                        .append(",\"cost\":null,\"note\":\"оценка по расстоянию (ESTIMATE)\"}");
            }
            sb.append('}'); // закрываем объект точки
        }
        sb.append("]}");
    }

    private String toJsonArray(List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(quote(values.get(i)));
        }
        return sb.append(']').toString();
    }

    private String quote(String value) {
        return JSON.writeValueAsString(value);
    }

    private String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private record PlannedPoint(CatalogPlace place, LocalTime start, LocalTime end,
                                int duration, TransportEstimate transport) {
    }
}
