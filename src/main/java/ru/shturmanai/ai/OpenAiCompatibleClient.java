package ru.shturmanai.ai;

import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.integration.catalog.CatalogPlace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import ru.shturmanai.service.provider.ProviderCallGate;
import ru.shturmanai.service.provider.ProviderOperation;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Клиент нейросети, совместимой с OpenAI API (/chat/completions).
 * Подходит для DeepSeek, GLM (Z.ai), OpenAI GPT, OpenRouter и других провайдеров:
 * провайдер выбирается переменными AI_BASE_URL и AI_MODEL в .env.
 */
@Component
public class OpenAiCompatibleClient implements AiClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClient.class);
    private static final String PROVIDER_LABEL = "Нейросеть";

    private final JsonMapper jsonMapper;
    private final RoutePromptBuilder routePromptBuilder;
    private final ChatPromptBuilder chatPromptBuilder;
    private final PackingPromptBuilder packingPromptBuilder;
    private final WeatherAdvicePromptBuilder weatherAdvicePromptBuilder;
    private final AiResponseParser responseParser;
    private final RestClient restClient;
    private final String completionUrl;
    private final String apiKey;
    private final String model;
    private final double temperature;
    private final int maxTokens;
    private final ProviderCallGate callGate;

    public OpenAiCompatibleClient(JsonMapper jsonMapper,
                                  RoutePromptBuilder routePromptBuilder,
                                  ChatPromptBuilder chatPromptBuilder,
                                  PackingPromptBuilder packingPromptBuilder,
                                  WeatherAdvicePromptBuilder weatherAdvicePromptBuilder,
                                  AiResponseParser responseParser,
                                  @Value("${app.ai.base-url}") String baseUrl,
                                  @Value("${app.ai.api-key}") String apiKey,
                                  @Value("${app.ai.model}") String model,
                                  @Value("${app.ai.temperature:0.7}") double temperature,
                                  @Value("${app.ai.max-tokens:4000}") int maxTokens,
                                  @Value("${app.ai.connect-timeout-seconds:5}") int connectTimeout,
                                  @Value("${app.ai.read-timeout-seconds:60}") int readTimeout, ProviderCallGate callGate) {
        if (baseUrl == null || baseUrl.isBlank())
            throw new IllegalStateException("Не задан AI_BASE_URL. Пример: https://api.deepseek.com/v1");
        if (apiKey == null || apiKey.isBlank())
            throw new IllegalStateException("Не задан AI_API_KEY. Впиши ключ своего провайдера в .env");
        if (model == null || model.isBlank())
            throw new IllegalStateException("Не задан AI_MODEL. Пример: deepseek-chat");
        this.jsonMapper = jsonMapper;
        this.routePromptBuilder = routePromptBuilder;
        this.chatPromptBuilder = chatPromptBuilder;
        this.packingPromptBuilder = packingPromptBuilder;
        this.weatherAdvicePromptBuilder = weatherAdvicePromptBuilder;
        this.responseParser = responseParser;
        this.completionUrl = buildCompletionUrl(baseUrl);
        this.apiKey = apiKey;
        this.model = model.trim();
        this.temperature = temperature;
        this.maxTokens = maxTokens;
        this.callGate = callGate;
        var factory = ProviderCallGate.requestFactory(connectTimeout, readTimeout);
        this.restClient = RestClient.builder().requestFactory(factory).build();
        log.info("OpenAiCompatibleClient инициализирован: model={}, maxTokens={}", this.model, maxTokens);
    }

    @Override
    public RouteGenerationResult generateRoute(RouteGenerationRequest request, List<CatalogPlace> candidates) {
        return generateRoute(request,candidates,null);
    }

    @Override
    public RouteGenerationResult generateRoute(RouteGenerationRequest request,List<CatalogPlace> candidates,
                                                TravelerPreferences.RouteHints hints) {
        log.info("Генерация маршрута для поездки {}", request.tripId());
        String text = callCompletion(routePromptBuilder.systemPrompt(),
                routePromptBuilder.userPrompt(request, candidates,hints), "route:" + request.tripId());
        return new RouteGenerationResult(text);
    }

    @Override
    public RouteGenerationResult generateDailySelection(RouteGenerationRequest request,List<DailyCatalogSelection.Day> days,
                                                         TravelerPreferences.RouteHints hints) {
        String system=routePromptBuilder.dailySystemPrompt();
        String user=routePromptBuilder.dailyUserPrompt(request,days,hints);
        log.info("Дневной отбор поездки {}: дней {}, вход {} bytes, выход до {} tokens",
                request.tripId(),days.size(),(system+user).getBytes(StandardCharsets.UTF_8).length,maxTokens);
        return new RouteGenerationResult(callCompletion(system,user,"daily-selection:"+request.tripId()));
    }

    @Override
    public TripPreparation.Extracted prepareTrip(TripPreparation.Fields fields,String message) {
        String text=callCompletion(TripPreparationPrompt.SYSTEM,
                TripPreparationPrompt.user(jsonMapper,fields,message),"trip-preparation",Math.min(maxTokens,1600));
        return TripPreparationPrompt.parse(jsonMapper,text,message);
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        return chat(request,null);
    }

    @Override
    public ChatResponse chat(ChatRequest request,TravelerPreferences preferences) {
        log.debug("Чат поездки {}", request.tripId());
        String text = callCompletion(chatPromptBuilder.systemPrompt(),
                chatPromptBuilder.userPrompt(request,preferences), "chat:" + request.tripId());
        try { return responseParser.parseChatResponse(text); }
        catch (AiResponseException e) {
            log.warn("Чат: используется текстовый ответ вместо структурированного");
            return new ChatResponse(trunc(text.trim(), 4000), List.of());
        }
    }

    @Override
    public PackingListResult generatePackingList(PackingGenerationRequest request) {
        log.info("Генерация чек-листа для поездки {}", request.tripId());
        String text = callCompletion(packingPromptBuilder.systemPrompt(),
                packingPromptBuilder.userPrompt(request), "packing:" + request.tripId());
        return packingPromptBuilder.parse(text);
    }

    @Override
    public WeatherAdviceResult generateWeatherAdvice(WeatherAdviceRequest request) {
        log.info("Генерация совета по погоде для поездки {}", request.tripId());
        String text = callCompletion(weatherAdvicePromptBuilder.systemPrompt(),
                weatherAdvicePromptBuilder.userPrompt(request), "advice:" + request.tripId());
        return weatherAdvicePromptBuilder.parse(text);
    }

    private String callCompletion(String systemPrompt, String userPrompt, String logTag) {
        return callCompletion(systemPrompt,userPrompt,logTag,maxTokens);
    }

    private String callCompletion(String systemPrompt,String userPrompt,String logTag,int outputLimit) {
        String requestBody = jsonMapper.writeValueAsString(buildRequestBody(systemPrompt, userPrompt,outputLimit));
        try {
            String raw = callGate.execute(ProviderOperation.AI_COMPLETION,
                    requestBody.getBytes(StandardCharsets.UTF_8).length, outputLimit, model, completionUrl,
                    () -> restClient.post()
                            .uri(completionUrl)
                            .header("Authorization", "Bearer " + apiKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(requestBody)
                            .retrieve().body(String.class));
            if (raw == null || raw.isBlank()) throw new ExternalServiceException(PROVIDER_LABEL + " вернула пустой ответ");
            String text = responseParser.extractAssistantText(raw);
            log.debug("{} {}: {} символов", PROVIDER_LABEL, logTag, text.length());
            return text;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new ExternalServiceException(status == 429 || status >= 500
                    ? PROVIDER_LABEL + " перегружена. Повтори позже"
                    : PROVIDER_LABEL + " отклонила запрос (HTTP " + status + ")");
        } catch (RestClientException e) {
            throw new ExternalServiceException(PROVIDER_LABEL + " недоступна. Повтори позже");
        }
    }

    private ObjectNode buildRequestBody(String systemPrompt, String userPrompt,int outputLimit) {
        ObjectNode body = jsonMapper.createObjectNode();
        body.put("model", model);
        ObjectNode sys = jsonMapper.createObjectNode();
        sys.put("role", "system"); sys.put("content", systemPrompt);
        ObjectNode usr = jsonMapper.createObjectNode();
        usr.put("role", "user"); usr.put("content", userPrompt);
        ArrayNode messages = jsonMapper.createArrayNode().add(sys).add(usr);
        body.set("messages", messages);
        ObjectNode opts = jsonMapper.createObjectNode();
        opts.put("temperature", temperature);
        opts.put("max_tokens", outputLimit);
        body.setAll(opts);
        return body;
    }

    private static String buildCompletionUrl(String baseUrl) {
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        if (trimmed.endsWith("/chat/completions")) return trimmed;
        return trimmed + "/chat/completions";
    }

    private static String trunc(String v, int max) { return v == null ? "" : (v.length() <= max ? v : v.substring(0, max)); }
}
