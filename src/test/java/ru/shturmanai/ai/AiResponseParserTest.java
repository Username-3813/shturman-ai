package ru.shturmanai.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiResponseParserTest {

    private AiResponseParser parser;

    @BeforeEach
    void setUp() { parser = new AiResponseParser(JsonMapper.builder().build()); }

    @Test
    @DisplayName("извлекает текст из стандартного ответа OpenAI-совместимого API")
    void standardResponse() {
        String body = """
                {"id":"1","choices":[{"index":0,"message":{"role":"assistant","content":"Привет"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5}}""";
        assertThat(parser.extractAssistantText(body)).isEqualTo("Привет");
    }

    @Test
    @DisplayName("бросает исключение если пустой ответ")
    void emptyBody() {
        assertThatThrownBy(() -> parser.extractAssistantText("")).isInstanceOf(AiResponseException.class);
    }

    @Test
    @DisplayName("бросает исключение при content filter")
    void contentFilter() {
        String body = """
                {"choices":[{"message":{"role":"assistant","content":""},"finish_reason":"content_filter"}]}""";
        assertThatThrownBy(() -> parser.extractAssistantText(body)).hasMessageContaining("content filter");
    }

    @Test
    @DisplayName("передаёт сообщение об ошибке провайдера")
    void providerError() {
        String body = """
                {"error":{"message":"Incorrect API key","type":"invalid_request_error"}}""";
        assertThatThrownBy(() -> parser.extractAssistantText(body))
                .isInstanceOf(AiResponseException.class)
                .hasMessageContaining("Incorrect API key");
    }

    @Test
    @DisplayName("бросает исключение, если в ответе нет choices")
    void noChoices() {
        assertThatThrownBy(() -> parser.extractAssistantText("{\"id\":\"1\"}"))
                .isInstanceOf(AiResponseException.class)
                .hasMessageContaining("choices");
    }

    @Test
    @DisplayName("парсит JSON с reply и changes")
    void parseChat() {
        String text = """
                {"reply":"Заменил","changes":[{"pointId":42,"name":"Столовая","costEstimate":350.00}]}""";
        ChatResponse response = parser.parseChatResponse(text);
        assertThat(response.reply()).isEqualTo("Заменил");
        assertThat(response.changes()).hasSize(1);
        assertThat(response.changes().get(0).pointId()).isEqualTo(42L);
        assertThat(response.changes().get(0).costEstimate()).isEqualByComparingTo(new BigDecimal("350.00"));
    }

    @Test
    @DisplayName("извлекает JSON чата из markdown-обёртки")
    void chatFencedJson() {
        String text = "```json\n{\"reply\":\"Готово\",\"changes\":[]}\n```";
        ChatResponse response = parser.parseChatResponse(text);
        assertThat(response.reply()).isEqualTo("Готово");
        assertThat(response.changes()).isEmpty();
    }

    @Test
    void parsesExpenseWithoutRounding() {
        var result=parser.parseChatResponse("""
                {"reply":"Предложение","changes":[],"expense":{"amount":650.01,"category":"FOOD"}}
                """);
        assertThat(result.expense().amount()).isEqualByComparingTo("650.01");
        assertThat(result.expense().category()).isEqualTo("FOOD");
    }

    @Test
    void malformedExpenseDoesNotBecomePayment() {
        for(String invalid:java.util.List.of("650.001","-650","\"650\"","10000000000","null")) {
            var result=parser.parseChatResponse("{\"reply\":\"Ответ\",\"changes\":[],\"expense\":{\"amount\":"+invalid+",\"category\":\"FOOD\"}}");
            assertThat(result.expense()).isNull();
        }
    }

    @Test
    @DisplayName("fallback: не-JSON текст становится reply")
    void fallbackToText() {
        ChatResponse response = parser.parseChatResponse("Просто текст");
        assertThat(response.reply()).isEqualTo("Просто текст");
        assertThat(response.changes()).isEmpty();
    }
}
