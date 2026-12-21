package ru.shturmanai.ai;

import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.service.provider.ProviderCallContext;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.catalog.DgisCatalogClient;
import ru.shturmanai.service.AiJobService;
import ru.shturmanai.service.ItineraryApplyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.entity.ServiceSwitch;

/**
 * Обработка задачи генерации (ТЗ 5.0, ФТ-020…033, ГТ-065).
 *
 * Основной режим: ИИ выбирает места, сервер планирует (ФТ-022).
 * Резервный режим SERVER_RULES (ГТ-065, КА-060): если ИИ недоступен, отключён
 * выключателем или вернул ошибку, сервер выполняет отбор самостоятельно по
 * правилам 0.4/ГТ-048 и передаёт тот же планировщик и валидатор. Результат
 * получает предупреждение AI_FALLBACK и режим SERVER_RULES.
 */
@Component
public class AiJobRunner {

    private static final Logger log = LoggerFactory.getLogger(AiJobRunner.class);

    private final AiJobService jobService;
    private final ItineraryApplyService applyService;
    private final AiClient aiClient;
    private final WeatherClient weatherClient;
    private final DgisCatalogClient catalogClient;
    private final ServerRulesRouteBuilder serverRulesBuilder;
    private final ru.shturmanai.service.SwitchService switchService;
    private final boolean fallbackEnabled;
    private final JsonMapper jsonMapper;

    public AiJobRunner(AiJobService jobService,
                       ItineraryApplyService applyService,
                       AiClient aiClient,
                       WeatherClient weatherClient,
                       DgisCatalogClient catalogClient,
                       ServerRulesRouteBuilder serverRulesBuilder,
                       ru.shturmanai.service.SwitchService switchService,
                       @Value("${app.generation.server-rules-fallback:true}") boolean fallbackEnabled,
                       JsonMapper jsonMapper) {
        this.jobService = jobService;
        this.applyService = applyService;
        this.aiClient = aiClient;
        this.weatherClient = weatherClient;
        this.catalogClient = catalogClient;
        this.serverRulesBuilder = serverRulesBuilder;
        this.switchService = switchService;
        this.fallbackEnabled = fallbackEnabled;
        this.jsonMapper = jsonMapper;
    }

    @Async("aiTaskExecutor")
    public void runNext() {
        if (!switchService.isEnabled(ServiceSwitch.Service.GENERATION)) return;
        var claim = jobService.claimNext().orElse(null);
        if (claim == null) return;
        new ProviderCallContext(claim.userId(), claim.id()).run(() -> processClaim(claim));
    }

    private void processClaim(AiJobService.ClaimedJob claim) {
        Long jobId = claim.id();
        String raw = null;
        try {
            checkCurrent(jobId);
            RouteGenerationRequest request = jsonMapper.readValue(claim.payload(), RouteGenerationRequest.class);
            request = request.withWeather(fetchWeather(request));
            checkCurrent(jobId);
            SelectionMode mode = SelectionMode.AI;

            try {
                switchService.requireEnabled(ServiceSwitch.Service.AI);
                raw = aiClient.generateRoute(request).rawResponse();
            } catch (ExternalServiceException e) {
                if (!fallbackEnabled) {
                    throw e;
                }
                log.warn("Задача {}: ИИ недоступен ({}), включается серверный отбор SERVER_RULES",
                        jobId, e.getMessage());
                checkCurrent(jobId);
                raw = serverRules(jobId, request);
                mode = SelectionMode.SERVER_RULES;
            }

            checkCurrent(jobId);
            var prepared = applyService.prepare(jobId, raw, request);
            checkCurrent(jobId);
            applyService.apply(jobId, raw, mode, request.weather(), prepared);
            log.info("Задача генерации {} обработана в режиме {}", jobId, mode);
        } catch (AiResponseException e) {
            jobService.fail(jobId, e.getMessage(), raw);
        } catch (ru.shturmanai.exception.RouteChangedException e) {
            log.warn("Задача генерации {}: {}", jobId, e.getMessage());
            jobService.fail(jobId, e.getMessage());
        } catch (ExternalServiceException e) {
            log.warn("Задача генерации {}: внешний сервис недоступен: {}", jobId, e.getMessage());
            jobService.fail(jobId, e.getMessage());
        } catch (Exception e) {
            log.error("Задача генерации {} завершилась ошибкой", jobId, e);
            jobService.fail(jobId, "Внутренняя ошибка генерации маршрута", raw);
        }
    }

    /**
     * Серверный отбор без ИИ (ГТ-065). Поиск выполняется через Places API 2ГИС
     * по интересам поездки; при отсутствии разрешённого источника мест генерация
     * останавливается с ошибкой — вымышленные места не создаются (КА-060).
     */
    private String serverRules(Long jobId, RouteGenerationRequest request) {
        if (!switchService.isEnabled(ru.shturmanai.entity.ServiceSwitch.Service.PLACES)) {
            throw new ExternalServiceException(
                    "ИИ недоступен, а поиск мест отключён: маршрут построить нельзя");
        }
        List<CatalogPlace> candidates = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (String interest : queryPhrases(request)) {
            checkCurrent(jobId);
            switchService.requireEnabled(ServiceSwitch.Service.PLACES);
            try {
                List<CatalogPlace> found = catalogClient.search(interest, request.latitude(), request.longitude());
                for (CatalogPlace place : found) {
                    if (place.externalId() == null) continue;
                    if (seen.contains(place.externalId())) continue;
                    seen.add(place.externalId());
                    candidates.add(place);
                }
            } catch (ExternalServiceException e) {
                log.warn("SERVER_RULES: поиск по фразе «{}» не удался: {}", interest, e.getMessage());
            }
        }
        if (candidates.isEmpty()) {
            // ГТ-065: при отсутствии разрешённого источника мест генерация останавливается
            throw new ExternalServiceException("NO_CANDIDATES: подходящие места не найдены");
        }
        return serverRulesBuilder.build(request, candidates);
    }

    private void checkCurrent(Long jobId) {
        switchService.requireEnabled(ServiceSwitch.Service.GENERATION);
        jobService.requireCurrent(jobId);
    }

    private WeatherForecast fetchWeather(RouteGenerationRequest request) {
        if (!switchService.isEnabled(ServiceSwitch.Service.WEATHER)) return null;
        try {
            return weatherClient.getForecast(request.latitude(), request.longitude(), request.startDate(), request.endDate());
        } catch (Exception e) {
            log.warn("Погода для поездки {} недоступна", request.tripId());
            return null;
        }
    }

    /** Фразы поиска по интересам поездки (ГТ-044, ГТ-005: не более 6 фраз на группу дней). */
    private List<String> queryPhrases(RouteGenerationRequest request) {
        List<String> phrases = new ArrayList<>();
        if (request.interests() != null) {
            for (String interest : request.interests()) {
                if (interest != null && !interest.isBlank()) {
                    phrases.add(interest.trim());
                }
                if (phrases.size() >= 6) break;
            }
        }
        if (phrases.isEmpty()) {
            phrases.add("достопримечательности");
        }
        return phrases;
    }
}
