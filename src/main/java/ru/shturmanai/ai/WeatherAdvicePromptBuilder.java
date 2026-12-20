package ru.shturmanai.ai;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Component
public class WeatherAdvicePromptBuilder {

    private static final Set<String> VERDICTS = Set.of("OK", "WATCH", "BAD");
    private static final int MAX_DAYS = 31;
    private static final int MAX_TEXT = 600;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private static final String SYSTEM_PROMPT = """
            Ты — туристический ассистент по России. Оцениваешь, как погода повлияет на уже составленный план поездки.

            Для каждого дня верни:
            - verdict: OK (погода не мешает), WATCH (условия сложные: дождь, сильный ветер, жара, мороз — план желательно скорректировать), BAD (опасно или бессмысленно гулять: гроза, ливень, гололёд, экстремальная температура).
            - advice: конкретный совет 1-3 предложения, привязанный к точкам плана дня. Например: «С 14:00 ожидается ливень — перенеси прогулку по набережной на утро и сходи в Краеведческий музей вместо парка». Если погода не мешает — короткое подтверждение, что план хорош.
            - general: общий совет по всей поездке (одна строка) или пустая строка.

            Правила:
            - Опирайся только на переданный прогноз и план, не выдумывай места.
            - Советы практичные: что заменить, что перенести, что взять с собой (зонт, вода, тёплая одежда).
            - Все тексты на русском языке.

            Верни СТРОГО JSON без пояснений и markdown-обёрток:

            {
              "days": [
                {"date": "YYYY-MM-DD", "verdict": "OK|WATCH|BAD", "advice": "Текст совета"}
              ],
              "general": "Общий совет или пустая строка"
            }""";

    public String systemPrompt() { return SYSTEM_PROMPT; }

    public String userPrompt(WeatherAdviceRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append("Город: ").append(request.city()).append('\n');
        sb.append("План и прогноз по дням:\n");
        for (WeatherAdviceRequest.DayContext day : request.days()) {
            sb.append("- ").append(day.date()).append(". Погода: ")
                    .append(day.weatherSummary() == null || day.weatherSummary().isBlank() ? "нет данных" : day.weatherSummary())
                    .append('\n');
            if (day.points() == null || day.points().isEmpty()) {
                sb.append("  Точек маршрута нет.\n");
            } else {
                for (String point : day.points()) sb.append("  · ").append(point).append('\n');
            }
        }
        sb.append("\nОцени план и верни JSON из system-инструкции.");
        return sb.toString();
    }

    public WeatherAdviceResult parse(String assistantText) {
        String json = extractJson(assistantText);
        JsonNode root;
        try { root = jsonMapper.readTree(json); }
        catch (JacksonException e) { throw new AiResponseException("Совет по погоде: ответ не является корректным JSON"); }

        JsonNode daysNode = root.path("days");
        if (!daysNode.isArray() || daysNode.isEmpty())
            throw new AiResponseException("Совет по погоде: в ответе нет days");

        List<WeatherAdviceResult.DayAdvice> days = new ArrayList<>();
        for (JsonNode node : daysNode) {
            if (days.size() >= MAX_DAYS) break;
            if (node == null || !node.isObject()) continue;
            String date = node.path("date").asText("").trim();
            if (date.isEmpty()) continue;
            String verdict = node.path("verdict").asText("").trim().toUpperCase();
            if (!VERDICTS.contains(verdict)) verdict = "WATCH";
            String advice = node.path("advice").asText("").trim();
            if (advice.length() > MAX_TEXT) advice = advice.substring(0, MAX_TEXT);
            days.add(new WeatherAdviceResult.DayAdvice(date, verdict, advice));
        }
        if (days.isEmpty()) throw new AiResponseException("Совет по погоде: все дни некорректны");

        String general = root.path("general").asText("").trim();
        if (general.length() > MAX_TEXT) general = general.substring(0, MAX_TEXT);
        return new WeatherAdviceResult(days, general.isEmpty() ? null : general);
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
