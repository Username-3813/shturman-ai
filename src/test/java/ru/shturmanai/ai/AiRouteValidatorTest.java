package ru.shturmanai.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiRouteValidatorTest {

    private AiRouteValidator validator;

    @BeforeEach
    void setUp() {
        validator = new AiRouteValidator(JsonMapper.builder().build(), 15);
    }

    private RouteGenerationRequest request(LocalDate start, LocalDate end, BigDecimal budget, int people) {
        return new RouteGenerationRequest(1L, "Казань",
                new BigDecimal("55.796289"), new BigDecimal("49.108795"), "Europe/Moscow",
                start, end, budget, people, people, 0, "RUB", List.of(), null, false, null);
    }

    private String wrap(String days, String warnings) {
        return "{\"days\":" + days + ",\"warnings\":" + (warnings == null ? "[]" : warnings) + "}";
    }

    private String dayJson(String date, String points) {
        return "{\"date\":\"" + date + "\",\"title\":\"День\",\"summary\":\"сводка\",\"points\":" + points + "}";
    }

    private String pointJson(String name, String type, String start, String end, String addr, Double lat, Double lng, String cost) {
        StringBuilder sb = new StringBuilder("{\"name\":\"").append(name).append("\",\"type\":\"").append(type).append("\"");
        if (start != null) sb.append(",\"startTime\":\"").append(start).append("\"");
        if (end != null) sb.append(",\"endTime\":\"").append(end).append("\"");
        if (addr != null) sb.append(",\"address\":\"").append(addr).append("\"");
        if (lat != null) sb.append(",\"latitude\":").append(lat);
        if (lng != null) sb.append(",\"longitude\":").append(lng);
        sb.append(",\"costEstimate\":").append(cost == null ? "0" : cost).append(",\"confidence\":0.9}");
        return sb.toString();
    }

    @Test
    @DisplayName("бросает исключение, если ответ не содержит JSON")
    void noJson() {
        assertThatThrownBy(() -> validator.validate("Просто текст", request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1)))
                .isInstanceOf(AiResponseException.class).hasMessageContaining("не содержит JSON");
    }

    @Test
    @DisplayName("бросает исключение, если нет дней")
    void emptyDays() {
        assertThatThrownBy(() -> validator.validate(wrap("[]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1)))
                .isInstanceOf(AiResponseException.class).hasMessageContaining("нет дней");
    }

    @Test
    @DisplayName("извлекает JSON из markdown-обёртки")
    void fencedJson() {
        String day = dayJson("2026-10-10", "[" + pointJson("Точка", "WALK", "10:00", "11:00", "Адрес", 55.79, 49.10, "0") + "]");
        String raw = "```json\n" + wrap("[" + day + "]", null) + "\n```";
        assertThat(validator.validate(raw, request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1)).days()).hasSize(1);
    }

    @Test
    @DisplayName("неизвестный тип точки отбрасывает её")
    void unknownType() {
        String day = dayJson("2026-10-10", "[" + pointJson("Плохая","RAILWAY","10:00","11:00","Адрес",55.79,49.10,"0") + "," + pointJson("Хорошая","WALK","12:00","13:00","Адрес",55.79,49.10,"0") + "]");
        var result = validator.validate(wrap("[" + day + "]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1));
        assertThat(result.days().get(0).points()).hasSize(1);
        assertThat(result.problems()).anyMatch(p -> p.contains("неизвестный тип"));
    }

    @Test
    @DisplayName("отрицательная стоимость отбрасывает точку")
    void negativeCost() {
        String day = dayJson("2026-10-10", "[" + pointJson("Дешёвая","FOOD","10:00","11:00","Адрес",55.79,49.10,"-100") + "," + pointJson("Хорошая","WALK","12:00","13:00","Адрес",55.79,49.10,"0") + "]");
        var result = validator.validate(wrap("[" + day + "]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1));
        assertThat(result.days().get(0).points()).hasSize(1);
    }

    @Test
    @DisplayName("warning при превышении бюджета в 1.5 раза")
    void overBudgetWarning() {
        String day = dayJson("2026-10-10", "[" + pointJson("Дорогая","ATTRACTION","10:00","11:00","Адрес",55.79,49.10,"1000") + "]");
        var result = validator.validate(wrap("[" + day + "]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("1000"), 2));
        assertThat(result.warnings()).anyMatch(w -> w.contains("превышает бюджет"));
    }

    private String pointJsonWithTransport(String name, String type, String start, String end, String transport) {
        StringBuilder sb = new StringBuilder("{\"name\":\"").append(name).append("\",\"type\":\"").append(type).append("\"");
        if (start != null) sb.append(",\"startTime\":\"").append(start).append("\"");
        if (end != null) sb.append(",\"endTime\":\"").append(end).append("\"");
        sb.append(",\"address\":\"Адрес\",\"latitude\":55.79,\"longitude\":49.10");
        sb.append(",\"costEstimate\":0,\"confidence\":0.9");
        if (transport != null) sb.append(",\"transportFromPrevious\":").append(transport);
        sb.append("}");
        return sb.toString();
    }

    @Test
    @DisplayName("корректный транспорт от предыдущей точки сохраняется")
    void validTransportKept() {
        String transport = "{\"mode\":\"METRO\",\"minutes\":15,\"cost\":60,\"note\":\"метро до центра\"}";
        String day = dayJson("2026-10-10", "[" + pointJsonWithTransport("Первая","WALK","10:00","11:00",null) + ","
                + pointJsonWithTransport("Вторая","WALK","11:30","12:30",transport) + "]");
        var result = validator.validate(wrap("[" + day + "]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1));
        var points = result.days().get(0).points();
        assertThat(points).hasSize(2);
        assertThat(points.get(1).transportFromPrevious()).isNotNull();
        assertThat(points.get(1).transportFromPrevious().mode()).isEqualTo(TransportMode.METRO);
        assertThat(points.get(1).transportFromPrevious().minutes()).isEqualTo(15);
        assertThat(points.get(1).transportFromPrevious().cost()).isEqualByComparingTo(new BigDecimal("60.00"));
    }

    @Test
    @DisplayName("неизвестный вид транспорта убирается с предупреждением, точка остаётся")
    void invalidTransportModeDropped() {
        String transport = "{\"mode\":\"HOVERBOARD\",\"minutes\":15,\"cost\":0}";
        String day = dayJson("2026-10-10", "[" + pointJsonWithTransport("Первая","WALK","10:00","11:00",null) + ","
                + pointJsonWithTransport("Вторая","WALK","11:30","12:30",transport) + "]");
        var result = validator.validate(wrap("[" + day + "]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1));
        var points = result.days().get(0).points();
        assertThat(points).hasSize(2);
        assertThat(points.get(1).transportFromPrevious()).isNull();
        assertThat(result.warnings()).anyMatch(w -> w.contains("неизвестный вид транспорта"));
    }

    @Test
    @DisplayName("некорректное время в пути убирает транспорт с предупреждением")
    void invalidTransportMinutesDropped() {
        String transport = "{\"mode\":\"TAXI\",\"minutes\":0,\"cost\":300}";
        String day = dayJson("2026-10-10", "[" + pointJsonWithTransport("Первая","WALK","10:00","11:00",null) + ","
                + pointJsonWithTransport("Вторая","WALK","11:30","12:30",transport) + "]");
        var result = validator.validate(wrap("[" + day + "]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("10000"), 1));
        var points = result.days().get(0).points();
        assertThat(points).hasSize(2);
        assertThat(points.get(1).transportFromPrevious()).isNull();
        assertThat(result.warnings()).anyMatch(w -> w.contains("время в пути"));
    }

    @Test
    @DisplayName("стоимость переездов учитывается в предупреждении о бюджете")
    void transportCostCountsInBudgetWarning() {
        String transport = "{\"mode\":\"TAXI\",\"minutes\":20,\"cost\":450}";
        String day = dayJson("2026-10-10", "[" + pointJsonWithTransport("Первая","WALK","10:00","11:00",null) + ","
                + pointJsonWithTransport("Вторая","WALK","11:30","12:30",transport) + "]");
        // Точки 0 ₽, но дорога 450 × 2 человека = 900 при бюджете 500 — почти в 2 раза выше
        var result = validator.validate(wrap("[" + day + "]", null), request(LocalDate.of(2026,10,10), LocalDate.of(2026,10,10), new BigDecimal("500"), 2));
        assertThat(result.warnings()).anyMatch(w -> w.contains("превышает бюджет"));
    }

    @Test
    void preservesUnknownPriceAndFareAlongsideExplicitZero() {
        String first = pointJsonWithTransport("Первая","WALK","10:00","11:00",null)
                .replace("\"costEstimate\":0", "\"costEstimate\":null");
        String second = pointJsonWithTransport("Вторая","WALK","11:30","12:30",
                "{\"mode\":\"METRO\",\"minutes\":15,\"cost\":null}");
        String day = dayJson("2026-10-10", "[" + first + "," + second + "]");
        LocalDate date = LocalDate.of(2026, 10, 10);
        var points = validator.validate(wrap("[" + day + "]", null),
                request(date, date, new BigDecimal("10000"), 1)).days().get(0).points();
        assertThat(points.get(0).cost()).isNull();
        assertThat(points.get(1).cost()).isEqualByComparingTo("0");
        assertThat(points.get(1).transportFromPrevious().cost()).isNull();
    }
}
