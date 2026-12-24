package ru.shturmanai.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Разбор ответов нейросети, совместимой с OpenAI API
 * (DeepSeek, GLM, GPT, OpenRouter и другие провайдеры).
 */
@Component
public class AiResponseParser {

    private static final Logger log = LoggerFactory.getLogger(AiResponseParser.class);
    private final JsonMapper jsonMapper;

    public AiResponseParser(JsonMapper jsonMapper) { this.jsonMapper = jsonMapper; }

    /**
     * Извлекает текст ассистента из ответа /chat/completions:
     * choices[0].message.content.
     */
    public String extractAssistantText(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) throw new AiResponseException("Пустой ответ нейросети");
        JsonNode root;
        try { root = jsonMapper.readTree(rawJson); }
        catch (JacksonException e) { throw new AiResponseException("Нейросеть вернула некорректный JSON"); }

        JsonNode error = root.path("error");
        if (error.isObject() && !error.path("message").isMissingNode()) {
            String message = error.path("message").asText("");
            throw new AiResponseException(message.isBlank() ? "Нейросеть вернула ошибку" : "Ошибка нейросети: " + message);
        }

        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty())
            throw new AiResponseException("Нейросеть: в ответе нет поля choices");

        JsonNode first = choices.get(0);
        String finishReason = first.path("finish_reason").asText("");
        if ("content_filter".equals(finishReason))
            throw new AiResponseException("Нейросеть заблокировала ответ (content filter)");

        String text = first.path("message").path("content").asText("");
        if (text.isBlank()) throw new AiResponseException("Нейросеть вернула пустой текст");
        return text;
    }

    public ChatResponse parseChatResponse(String assistantText) {
        String json = extractJson(assistantText);
        JsonNode root;
        try { root = jsonMapper.readTree(json); }
        catch (JacksonException e) {
            return new ChatResponse(truncate(assistantText.trim(), 4000), List.of());
        }

        String reply = root.path("reply").asText("");
        if (reply.isBlank()) reply = root.path("text").asText(root.path("message").asText(""));
        if (reply.isBlank() && root.path("changes").isMissingNode())
            throw new AiResponseException("Чат: нет поля reply в ответе нейросети");

        List<ChatResponse.PointChange> changes = new ArrayList<>();
        JsonNode changesNode = root.path("changes");
        if (changesNode.isArray()) {
            for (JsonNode c : changesNode) {
                ChatResponse.PointChange change = parseChange(c);
                if (change != null) changes.add(change);
            }
        }
        return new ChatResponse(truncate(reply.strip(), 4000), changes,parseExpense(root.path("expense")));
    }

    private ChatResponse.ExpenseSuggestion parseExpense(JsonNode node) {
        if (!node.isObject()) return null;
        var amount=node.path("amount");
        var category=node.path("category");
        // Не используем bd(): округление цены из модели недопустимо для факта.
        if (!amount.isNumber() || !category.isTextual()) return null;
        String raw=amount.asText();
        if(raw.length()>32 || !raw.matches("[0-9]{1,10}(?:\\.[0-9]{1,2})?")) return null;
        return new ChatResponse.ExpenseSuggestion(new BigDecimal(raw),category.asText());
    }

    private ChatResponse.PointChange parseChange(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        Long pointId = parseLong(node.path("pointId"));
        if (pointId == null) pointId = parseLong(node.path("id"));
        if (pointId == null) { log.warn("Чат: change без pointId, пропускаю"); return null; }
        JsonNode removeTransport = node.path("removeTransport");
        Boolean remove = removeTransport.isMissingNode() || removeTransport.isNull()
                ? null : removeTransport.asBoolean(false);
        return new ChatResponse.PointChange(
                pointId, str(node.path("name")), str(node.path("type")), str(node.path("address")),
                bd(node.path("costEstimate")), str(node.path("description")),
                str(node.path("transportMode")), parseInt(node.path("transportMinutes")),
                bd(node.path("transportCost")), str(node.path("transportNote")), remove);
    }

    private String extractJson(String text) {
        if (text == null) return "";
        String t = text.trim();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            if (nl > 0) t = t.substring(nl + 1);
            int lf = t.lastIndexOf("```");
            if (lf > 0) t = t.substring(0, lf);
            t = t.trim();
        }
        int from = t.indexOf('{'), to = t.lastIndexOf('}');
        if (from < 0 || to <= from) return t;
        return t.substring(from, to + 1);
    }

    private Long parseLong(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return null;
        if (n.isNumber()) return n.asLong();
        String t = n.asText("").trim();
        if (t.isEmpty()) return null;
        try { return Long.parseLong(t); } catch (NumberFormatException e) { return null; }
    }
    private Integer parseInt(JsonNode n) {
        Long v = parseLong(n);
        if (v == null || v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) return null;
        return v.intValue();
    }
    private String str(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return null;
        String t = n.asText("").trim();
        return t.isEmpty() ? null : t;
    }
    private BigDecimal bd(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return null;
        if (n.isNumber()) return n.decimalValue().setScale(2, RoundingMode.HALF_UP);
        String t = n.asText("").trim();
        if (t.isEmpty()) return null;
        try { return new BigDecimal(t).setScale(2, RoundingMode.HALF_UP); } catch (NumberFormatException e) { return null; }
    }
    private String truncate(String v, int max) { return v == null ? "" : (v.length() <= max ? v : v.substring(0, max)); }
}
