package ru.shturmanai.ai;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
public class PackingPromptBuilder {

    private static final Set<String> CATEGORIES =
            Set.of("CLOTHES", "HYGIENE", "TECH", "DOCUMENTS", "MEDICINE", "FOOD", "OTHER");
    private static final int MAX_ITEMS = 40;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private static final String SYSTEM_PROMPT = """
            Ты — опытный туристический консультант. Составляешь список вещей (чек-лист сборов) для поездки по России.

            Требования:
            - Список практичный: без очевидной экзотики, учитывай город, сезон, длительность поездки, погоду и состав группы.
            - Каждый item: name (краткое название вещи), category (одна из: CLOTHES, HYGIENE, TECH, DOCUMENTS, MEDICINE, FOOD, OTHER), quantity (штук на группу), reason (одним предложением, почему).
            - Если по прогнозу возможны осадки — добавь зонт или дождевик; при морозе — тёплые вещи; при жаре — панаму и воду.
            - Если поездка с детьми — добавь детские вещи.
            - Количество считай на всю группу (peopleCount).
            - Документы, зарядки, аптечка первой необходимости — всегда.
            - Максимум 25 items, отсортируй от важных к второстепенным.

            Верни СТРОГО JSON без пояснений и markdown-обёрток:

            {
              "items": [
                {"name": "Паспорт", "category": "DOCUMENTS", "quantity": 2, "reason": "Для заселения и билетов"}
              ]
            }""";

    public String systemPrompt() { return SYSTEM_PROMPT; }

    public String userPrompt(PackingGenerationRequest request) {
        long days = Math.max(1, ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1);
        String month = request.startDate().getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.forLanguageTag("ru"));

        StringBuilder sb = new StringBuilder();
        sb.append("Город: ").append(request.city()).append('\n');
        sb.append("Даты: ").append(request.startDate()).append(" — ").append(request.endDate())
                .append(" (").append(days).append(" дн., ").append(month).append(")\n");
        sb.append("Человек в группе: ").append(request.peopleCount()).append('\n');
        sb.append("Поездка с детьми: ").append(request.withChildren() ? "да" : "нет").append('\n');
        if (request.interests() != null && !request.interests().isEmpty())
            sb.append("Интересы: ").append(String.join(", ", request.interests())).append('\n');

        appendWeather(sb, request.weather());

        sb.append("\nСоставь чек-лист в формате JSON из system-инструкции.");
        return sb.toString();
    }

    private void appendWeather(StringBuilder sb, ru.shturmanai.integration.weather.WeatherForecast weather) {
        if (weather == null || weather.days() == null || weather.days().isEmpty()) {
            sb.append("Погода: прогноз недоступен, ориентируйся на сезон.\n");
            return;
        }
        sb.append("Прогноз погоды:\n");
        for (var day : weather.days()) {
            sb.append("  ").append(day.date()).append(": ");
            if (day.description() != null) sb.append(day.description());
            if (day.temperatureMin() != null && day.temperatureMax() != null)
                sb.append(", ").append(day.temperatureMin()).append("…").append(day.temperatureMax()).append(" °C");
            if (day.precipitationProb() != null && day.precipitationProb() > 0)
                sb.append(", осадки ").append(day.precipitationProb()).append("%");
            sb.append('\n');
        }
    }

    public PackingListResult parse(String assistantText) {
        String json = extractJson(assistantText);
        JsonNode root;
        try { root = jsonMapper.readTree(json); }
        catch (JacksonException e) { throw new AiResponseException("Чек-лист: ответ не является корректным JSON"); }

        JsonNode itemsNode = root.path("items");
        if (!itemsNode.isArray() || itemsNode.isEmpty())
            throw new AiResponseException("Чек-лист: в ответе нет items");

        List<PackingListResult.Item> items = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        int index = 0;
        for (JsonNode node : itemsNode) {
            index++;
            if (items.size() >= MAX_ITEMS) break;
            if (node == null || !node.isObject()) continue;
            String name = node.path("name").asText("").trim();
            if (name.isEmpty()) { warnings.add("Пункт №" + index + ": пустое название, пропущен"); continue; }
            if (name.length() > 255) name = name.substring(0, 255);
            if (!seen.add(name.toLowerCase(Locale.ROOT))) { warnings.add("«" + name + "»: повтор, пропущен"); continue; }

            String category = node.path("category").asText("").trim().toUpperCase(Locale.ROOT);
            if (!CATEGORIES.contains(category)) {
                warnings.add("«" + name + "»: неизвестная категория, заменена на OTHER");
                category = "OTHER";
            }
            int quantity = node.path("quantity").asInt(1);
            if (quantity < 1) quantity = 1;
            if (quantity > 100) quantity = 100;
            String reason = node.path("reason").asText("").trim();
            if (reason.length() > 500) reason = reason.substring(0, 500);
            items.add(new PackingListResult.Item(name, category, quantity, reason.isEmpty() ? null : reason));
        }
        if (items.isEmpty()) throw new AiResponseException("Чек-лист: все пункты некорректны");
        return new PackingListResult(items, warnings);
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
}
