package ru.shturmanai.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PackingPromptBuilderTest {

    private PackingPromptBuilder builder;

    @BeforeEach
    void setUp() { builder = new PackingPromptBuilder(); }

    private PackingGenerationRequest request() {
        return new PackingGenerationRequest(1L, "Казань",
                LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 12), 2, false,
                java.util.List.of("музеи"), null);
    }

    @Test
    @DisplayName("парсит список вещей и нормализует категорию/количество")
    void parseItems() {
        String raw = """
                {"items":[
                  {"name":"Паспорт","category":"DOCUMENTS","quantity":2,"reason":"Для билетов"},
                  {"name":"Зонт","category":"DRY","quantity":0,"reason":"Осадки 60%"},
                  {"name":"Паспорт","category":"DOCUMENTS","quantity":1,"reason":"повтор"},
                  {"name":"","category":"OTHER","quantity":1,"reason":"пустое"}
                ]}""";
        PackingListResult result = builder.parse(raw);
        assertThat(result.items()).hasSize(2);
        assertThat(result.items().get(0).category()).isEqualTo("DOCUMENTS");
        assertThat(result.items().get(1).category()).isEqualTo("OTHER");
        assertThat(result.items().get(1).quantity()).isEqualTo(1);
        assertThat(result.warnings()).anyMatch(w -> w.contains("неизвестная категория"));
        assertThat(result.warnings()).anyMatch(w -> w.contains("повтор"));
        assertThat(result.warnings()).anyMatch(w -> w.contains("пустое название"));
    }

    @Test
    @DisplayName("бросает исключение, если items пустые")
    void emptyItems() {
        assertThatThrownBy(() -> builder.parse("{\"items\":[]}"))
                .isInstanceOf(AiResponseException.class)
                .hasMessageContaining("нет items");
    }

    @Test
    @DisplayName("userPrompt содержит город, даты и погоду")
    void userPromptContainsContext() {
        String prompt = builder.userPrompt(request());
        assertThat(prompt).contains("Казань", "2026-07-10", "2026-07-12", "Погода: прогноз недоступен");
    }
}
