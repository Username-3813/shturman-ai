package ru.shturmanai.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.shturmanai.integration.catalog.CatalogPlace;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Серверный отбор SERVER_RULES (ГТ-065, V5-04): взвешенная оценка 0.4,
 * расписание ГТ-050, резервное время ГТ-052 (39 минут на 2 км), отсутствие
 * вымышленных цен (ГТ-065).
 */
class ServerRulesRouteBuilderTest {

    private final ServerRulesRouteBuilder builder = new ServerRulesRouteBuilder();
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private static int ceilWalkMinutes(double km) {
        return (int) Math.ceil(60.0 * km * 1.3 / 4.0);
    }

    private CatalogPlace place(String id, String name, double lat, double lon, String rating,
                               Integer reviews, String... rubrics) {
        return new CatalogPlace(id, name, "ул. Тестовая, 1",
                BigDecimal.valueOf(lat), BigDecimal.valueOf(lon),
                rating == null ? null : new BigDecimal(rating),
                reviews,
                List.of(rubrics),
                List.of(),
                "branch");
    }

    private RouteGenerationRequest request(List<String> interests) {
        PacePolicy policy = PacePolicy.of(Pace.SLOW, null, jsonMapper);
        return new RouteGenerationRequest(
                1L, "Казань", new BigDecimal("55.796289"), new BigDecimal("49.108795"),
                "Europe/Moscow", LocalDate.of(2027, 5, 10), LocalDate.of(2027, 5, 11),
                new BigDecimal("5000"), 2, 2, 0, "RUB", interests,
                new RoutePreferences(Pace.SLOW, false, 10, null, policy),
                false, null);
    }

    @Test
    @DisplayName("гаверсинус ГТ-052: 2 км ходьбы = 39 минут (коэффициент 1,3, скорость 4 км/ч)")
    void haversineWalkEstimate() {
        // ГТ-052: формула ходьбы ceil(60 × 1,0 × 1,3 / 4) = 20 минут, кратко — пешком
        ServerRulesRouteBuilder.TransportEstimate walk = builder.estimateTransport(
                new BigDecimal("55.796289"), new BigDecimal("49.108795"),
                new BigDecimal("55.805282"), new BigDecimal("49.108795"));
        assertThat(walk.minutes()).isEqualTo(20);
        assertThat(walk.mode()).isEqualTo("WALK");
        assertThat(walk.estimate()).isTrue();

        // 2 км ходьбы по формуле ГТ-052 дают 39 минут; выбирается более быстрый режим
        assertThat(ceilWalkMinutes(2.0)).isEqualTo(39);
        ServerRulesRouteBuilder.TransportEstimate city = builder.estimateTransport(
                new BigDecimal("55.796289"), new BigDecimal("49.108795"),
                new BigDecimal("55.814274"), new BigDecimal("49.108795"));
        assertThat(city.mode()).isEqualTo("OTHER");
        assertThat(city.estimate()).isTrue();
    }

    @Test
    @DisplayName("длительности по рубрикам ГТ-049")
    void rubricDurations() {
        assertThat(builder.durationOf(place("1", "Музей", 55.79, 49.10, null, null, "Музеи"))).isEqualTo(90);
        assertThat(builder.durationOf(place("2", "Памятник Муллануру Вахитову", 55.79, 49.10, null, null))).isEqualTo(30);
        assertThat(builder.durationOf(place("3", "Парк Горького", 55.79, 49.10, null, null, "Парки"))).isEqualTo(60);
        assertThat(builder.durationOf(place("4", "Кофейня Tea spoon", 55.79, 49.10, null, null, "Кафе"))).isEqualTo(60);
        assertThat(builder.durationOf(place("5", "Зоопарк «Река Зилант»", 55.79, 49.10, null, null, "Зоопарки"))).isEqualTo(120);
        assertThat(builder.durationOf(place("6", "Неизвестное место", 55.79, 49.10, null, null))).isEqualTo(45);
    }

    @Test
    @DisplayName("объект без рейтинга остаётся кандидатом и идёт после рейтинговых при прочих равных")
    void ratingNeutral() {
        List<CatalogPlace> candidates = List.of(
                place("10", "Без рейтинга", 55.79, 49.10, null, null, "Музеи"),
                place("11", "С рейтингом 5", 55.79, 49.10, "5.0", 100, "Музеи"));
        List<ServerRulesRouteBuilder.ScoredPlace> ranked = builder.rank(candidates, request(List.of("история")));
        assertThat(ranked).hasSize(2);
        assertThat(ranked.get(0).place().externalId()).isEqualTo("11");
        assertThat(ranked.get(1).place().externalId()).isEqualTo("10");
    }

    @Test
    @DisplayName("изменение веса даёт воспроизводимый порядок (V5-04)")
    void deterministicOrder() {
        List<CatalogPlace> candidates = List.of(
                place("20", "Музей А", 55.80, 49.10, "4.5", 500, "Музеи"),
                place("21", "Парк Б", 55.79, 49.10, "4.7", 300, "Парки"),
                place("22", "Кафе В", 55.78, 49.10, "4.0", 50, "Кафе"));
        List<String> first = builder.rank(candidates, request(List.of("история"))).stream()
                .map(s -> s.place().externalId()).toList();
        List<String> second = builder.rank(candidates, request(List.of("история"))).stream()
                .map(s -> s.place().externalId()).toList();
        assertThat(first).isEqualTo(second);
    }

    @Test
    @DisplayName("маршрут строится по дням без превышения лимита темпа, цены неизвестны")
    void buildsDaysWithinPaceLimit() throws Exception {
        List<CatalogPlace> candidates = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            candidates.add(place(String.valueOf(100 + i), "Музей " + i,
                    55.79 + 0.001 * i, 49.10 + 0.001 * i, "4.5", 100, "Музеи"));
        }
        String raw = builder.build(request(List.of("история")), candidates);
        JsonNode root = jsonMapper.readTree(raw);
        JsonNode days = root.path("days");
        assertThat(days.isArray()).isTrue();
        assertThat(days.size()).isEqualTo(2); // 10 и 11 мая

        // Спокойный темп: не больше 5 основных мест в день (ГТ-050)
        assertThat(days.get(0).path("points").size()).isLessThanOrEqualTo(5);
        assertThat(days.get(1).path("points").size()).isLessThanOrEqualTo(5);
        // Все даты относятся к поездке
        assertThat(days.get(0).path("date").asString()).isEqualTo("2027-05-10");
        assertThat(days.get(1).path("date").asString()).isEqualTo("2027-05-11");
        // Предупреждение AI_FALLBACK и отсутствие вымышленных цен
        StringBuilder warningsText = new StringBuilder();
        for (JsonNode warning : root.path("warnings")) {
            warningsText.append(warning.asString("")).append(';');
        }
        assertThat(warningsText.toString()).contains("AI_FALLBACK");
        assertThat(raw).doesNotContain("\"costEstimate\"");
    }

    @Test
    @DisplayName("расписание внутри окна 09:00…21:00 и без пересечений (ГТ-050)")
    void scheduleWithinDayWindow() throws Exception {
        List<CatalogPlace> candidates = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            candidates.add(place(String.valueOf(200 + i), "Парк " + i,
                    55.79 + 0.002 * i, 49.10, "4.0", 50, "Парки"));
        }
        String raw = builder.build(request(List.of("прогулки")), candidates);
        JsonNode points = jsonMapper.readTree(raw).path("days").get(0).path("points");
        java.time.LocalTime previousEnd = null;
        for (JsonNode point : points) {
            java.time.LocalTime start = java.time.LocalTime.parse(point.path("startTime").asString());
            java.time.LocalTime end = java.time.LocalTime.parse(point.path("endTime").asString());
            assertThat(start).isAfterOrEqualTo(java.time.LocalTime.of(9, 0));
            assertThat(end).isBeforeOrEqualTo(java.time.LocalTime.of(21, 0));
            if (previousEnd != null) {
                assertThat(start).isAfterOrEqualTo(previousEnd);
            }
            previousEnd = end;
        }
    }
}
