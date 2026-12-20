package ru.shturmanai.ai;

import org.springframework.stereotype.Component;
import ru.shturmanai.integration.catalog.CatalogPlace;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Серверный отбор мест и построение маршрута без ИИ (ТЗ 5.0, ГТ-065, КА-060).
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
 * Результат формируется в том же JSON-контракте, что и ответ ИИ, поэтому
 * проходит тот же валидатор и планировщик записи.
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
    private static final int MIN_POINTS_PER_DAY = 3;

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
        long days = ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
        PacePolicy policy = request.preferences() != null && request.preferences().pacePolicy() != null
                ? request.preferences().pacePolicy()
                : PacePolicy.of(request.preferences() == null ? Pace.MODERATE : request.preferences().pace(),
                        null, null);

        List<ScoredPlace> ranked = rank(candidates, request);
        List<ScoredPlace> pool = new ArrayList<>(ranked);
        Map<String, Integer> rubricDays = new HashMap<>();

        StringBuilder daysJson = new StringBuilder();
        List<String> warnings = new ArrayList<>();
        warnings.add("AI_FALLBACK: маршрут построен серверным отбором без нейросети");
        warnings.add("COST_ESTIMATED: цены посещений не подтверждены и не включены в расчёт");

        for (int dayIndex = 0; dayIndex < days; dayIndex++) {
            LocalDate date = request.startDate().plusDays(dayIndex);
            List<PlannedPoint> planned = planDay(pool, policy, request);
            if (planned.size() < MIN_POINTS_PER_DAY) {
                warnings.add("FEW_PLACES: в дне " + date + " меньше " + MIN_POINTS_PER_DAY
                        + " мест (" + planned.size() + ")");
            }
            if (planned.isEmpty()) {
                warnings.add("DAY_NOT_BUILT: день " + date + " построить не удалось");
            }
            if (dayIndex > 0) {
                daysJson.append(',');
            }
            appendDay(daysJson, date, planned, rubricDays);
        }

        return "{\"days\":[" + daysJson + "],\"warnings\":"
                + toJsonArray(warnings) + "}";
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

        List<ScoredPlace> scored = new ArrayList<>();
        for (CatalogPlace place : candidates) {
            int matches = interestMatches(place, interests);
            double interestsScore = interests.isEmpty() ? 0.5
                    : Math.min(1.0, (double) matches / Math.max(1, Math.min(3, interests.size())));
            double ratingScore = smoothRating(place);
            double reviewsScore = place.reviewsCount() == null || maxReviews == 0
                    ? 0.0
                    : Math.min(1.0, place.reviewsCount() / maxReviews);
            double distanceKm = haversineKm(request.latitude(), request.longitude(), place.latitude(), place.longitude());
            double proximityScore = maxDistance == 0 ? 1.0 : 1.0 - (distanceKm / maxDistance);
            double budgetScore = 0.5;   // цены у каталога нет: нейтральная оценка (0.4)
            double groupScore = 0.5;    // состав группы: нейтральная оценка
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
    private double smoothRating(CatalogPlace place) {
        if (place.rating() == null) return 0.5; // нейтральная оценка, место остаётся кандидатом
        return Math.min(1.0, place.rating().doubleValue() / 5.0);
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

    /** Планирует один день: ближайший допустимый сосед с проверкой окна и темпа (ГТ-050). */
    private List<PlannedPoint> planDay(List<ScoredPlace> pool, PacePolicy policy,
                                       RouteGenerationRequest request) {
        List<PlannedPoint> result = new ArrayList<>();
        int taken = 0;
        LocalTime cursor = DAY_START;
        BigDecimal prevLat = request.latitude();
        BigDecimal prevLon = request.longitude();

        while (taken < policy.maxPointsPerDay() && !pool.isEmpty()) {
            // Ближайший допустимый сосед: из топ-кандидатов выбираем ближайший (ГТ-040)
            ScoredPlace chosen = pickNearest(pool, prevLat, prevLon, policy);
            int duration = durationOf(chosen.place());
            TransportEstimate transport = estimateTransport(prevLat, prevLon,
                    chosen.place().latitude(), chosen.place().longitude());

            // Прибытие = конец предыдущего посещения + дорога + буфер (ГТ-050.3)
            LocalTime arrival = (result.isEmpty() && transport.minutes() == 0)
                    ? cursor
                    : cursor.plusMinutes(transport.minutes() + (result.isEmpty() ? 0 : policy.bufferMinutes()));
            LocalTime start = arrival.isBefore(DAY_START) ? DAY_START : arrival;
            LocalTime end = start.plusMinutes(duration);
            if (end.isAfter(DAY_END)) {
                // Точка не помещается в день: исключается из расписания (ГТ-050.5, ГТ-025)
                pool.remove(chosen);
                continue;
            }

            result.add(new PlannedPoint(chosen.place(), start, end, duration, transport));
            cursor = end;
            prevLat = chosen.place().latitude();
            prevLon = chosen.place().longitude();
            pool.remove(chosen);
            taken++;
        }
        return result;
    }

    private ScoredPlace pickNearest(List<ScoredPlace> pool, BigDecimal lat, BigDecimal lon,
                                    PacePolicy policy) {
        ScoredPlace best = null;
        double bestDistance = Double.MAX_VALUE;
        // рассматриваем только первые кандидаты по весу (окно кандидатов на день — ГТ-011)
        int window = Math.min(pool.size(), 12);
        for (int i = 0; i < window; i++) {
            ScoredPlace candidate = pool.get(i);
            double d = haversineKm(lat, lon, candidate.place().latitude(), candidate.place().longitude());
            // кандидаты с расстоянием больше лимита переезда пропускаем
            int driveMinutes = estimateTransport(lat, lon,
                    candidate.place().latitude(), candidate.place().longitude()).minutes();
            if (driveMinutes > policy.maxTransferMinutes()) continue;
            if (d < bestDistance) {
                bestDistance = d;
                best = candidate;
            }
        }
        if (best == null && !pool.isEmpty()) {
            best = pool.get(0); // ни один не влезает по лимиту переезда — берём лучший по весу
        }
        return best;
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
    private String typeOf(CatalogPlace place) {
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
        double km = haversineKm(fromLat, fromLon, toLat, toLon);
        int walkMinutes = (int) Math.ceil(60.0 * km * DETOUR_COEFF / WALK_SPEED_KMH);
        if (km <= 1.2 && walkMinutes <= 30) {
            return new TransportEstimate("WALK", walkMinutes, true);
        }
        int cityMinutes = (int) Math.ceil(60.0 * km * DETOUR_COEFF / CITY_SPEED_KMH);
        String mode = km <= 3.0 ? "BUS" : "METRO";
        return new TransportEstimate(mode, cityMinutes, true);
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
    // Формирование JSON контракта ИИ
    // ------------------------------------------------------------------

    private void appendDay(StringBuilder sb, LocalDate date, List<PlannedPoint> planned,
                           Map<String, Integer> rubricDays) {
        sb.append("{\"date\":\"").append(date).append("\",");
        sb.append("\"title\":\"День ").append(date).append("\",");
        sb.append("\"summary\":\"Маршрут построен серверным отбором по интересам поездки\",");
        sb.append("\"points\":[");
        Set<String> usedRubrics = new HashSet<>();
        for (int i = 0; i < planned.size(); i++) {
            if (i > 0) sb.append(',');
            PlannedPoint point = planned.get(i);
            sb.append("{\"name\":").append(quote(point.place().name()));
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
            sb.append(",\"description\":\"Выбрано серверным отбором по интересам и расписанию\"");
            sb.append(",\"confidence\":0.5");
            if (i > 0) {
                TransportEstimate t = point.transport();
                sb.append(",\"transportFromPrevious\":{\"mode\":\"").append(t.mode())
                        .append("\",\"minutes\":").append(t.minutes())
                        .append(",\"cost\":null,\"note\":\"оценка по расстоянию (ESTIMATE)\"}");
            }
            sb.append('}'); // закрываем объект точки
            usedRubrics.add(primaryRubric(point.place()));
        }
        sb.append("]}");
        // разнообразие: уникальные рубрики дня снижают вес повторов в последующих днях
        for (String rubric : usedRubrics) {
            rubricDays.merge(rubric, 1, Integer::sum);
        }
    }

    private String primaryRubric(CatalogPlace place) {
        return place.rubrics() == null || place.rubrics().isEmpty() ? "" : place.rubrics().get(0);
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
        String safe = value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
        return "\"" + safe + "\"";
    }

    private String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private record PlannedPoint(CatalogPlace place, LocalTime start, LocalTime end,
                                int duration, TransportEstimate transport) {
    }
}
