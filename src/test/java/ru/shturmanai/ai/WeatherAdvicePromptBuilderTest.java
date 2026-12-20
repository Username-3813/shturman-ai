package ru.shturmanai.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WeatherAdvicePromptBuilderTest {

    private WeatherAdvicePromptBuilder builder;

    @BeforeEach
    void setUp() { builder = new WeatherAdvicePromptBuilder(); }

    @Test
    @DisplayName("парсит советы и нормализует вердикт")
    void parseAdvice() {
        String raw = """
                {"days":[
                  {"date":"2026-07-10","verdict":"OK","advice":"План хороший"},
                  {"date":"2026-07-11","verdict":"Дождь","advice":"Перенеси прогулку в музей"}
                ],"general":"Бери зонт"}""";
        WeatherAdviceResult result = builder.parse(raw);
        assertThat(result.days()).hasSize(2);
        assertThat(result.days().get(0).verdict()).isEqualTo("OK");
        assertThat(result.days().get(1).verdict()).isEqualTo("WATCH");
        assertThat(result.general()).isEqualTo("Бери зонт");
    }

    @Test
    @DisplayName("бросает исключение, если days пустые")
    void emptyDays() {
        assertThatThrownBy(() -> builder.parse("{\"days\":[]}"))
                .isInstanceOf(AiResponseException.class)
                .hasMessageContaining("нет days");
    }

    @Test
    @DisplayName("userPrompt содержит даты, погоду и точки плана")
    void userPromptContainsContext() {
        WeatherAdviceRequest request = new WeatherAdviceRequest(1L, "Казань", List.of(
                new WeatherAdviceRequest.DayContext("2026-07-10", "10 июля, ясно, 20…26 °C",
                        List.of("10:00 Кремль", "14:00 Набережная (добраться: метро, 15 мин)"))));
        String prompt = builder.userPrompt(request);
        assertThat(prompt).contains("Казань", "2026-07-10", "Кремль", "метро, 15 мин");
    }
}
