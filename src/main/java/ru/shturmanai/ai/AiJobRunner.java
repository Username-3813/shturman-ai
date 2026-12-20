package ru.shturmanai.ai;

import ru.shturmanai.entity.SelectionMode;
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
import java.util.Optional;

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
    private final DgisCatalogClient catalogClient;
    private final ServerRulesRouteBuilder serverRulesBuilder;
    private final ru.shturmanai.service.SwitchService switchService;
    private final boolean fallbackEnabled;
    private final JsonMapper jsonMapper;

    public AiJobRunner(AiJobService jobService,
                       ItineraryApplyService applyService,
                       AiClient aiClient,
                       DgisCatalogClient catalogClient,
                       ServerRulesRouteBuilder serverRulesBuilder,
                       ru.shturmanai.service.SwitchService switchService,
                       @Value("${app.generation.server-rules-fallback:true}") boolean fallbackEnabled,
                       JsonMapper jsonMapper) {
        this.jobService = jobService;
        this.applyService = applyService;
        this.aiClient = aiClient;
        this.catalogClient = catalogClient;
        this.serverRulesBuilder = serverRulesBuilder;
        this.switchService = switchService;
        this.fallbackEnabled = fallbackEnabled;
        this.jsonMapper = jsonMapper;
    }

    @Async("aiTaskExecutor")
    public void run(Long jobId) {
        String raw = null;
        try {
            Optional<String> payload = jobService.start(jobId);
            if (payload.isEmpty()) {
                return;
            }
            RouteGenerationRequest request = jsonMapper.readValue(payload.get(), RouteGenerationRequest.class);
            SelectionMode mode = SelectionMode.AI;

            try {
                raw = aiClient.generateRoute(request).rawResponse();
            } catch (ExternalServiceException e) {
                if (!fallbackEnabled) {
                    throw e;
                }
                log.warn("Задача {}: ИИ недоступен ({}), включается серверный отбор SERVER_RULES",
                        jobId, e.getMessage());
                raw = serverRules(request);
                mode = SelectionMode.SERVER_RULES;
            }

            applyService.apply(jobId, raw, mode);
            log.info("Задача генерации {} обработана в режиме {}", jobId, mode);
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
    private String serverRules(RouteGenerationRequest request) {
        if (!switchService.isEnabled(ru.shturmanai.entity.ServiceSwitch.Service.PLACES)) {
            throw new ExternalServiceException(
                    "ИИ недоступен, а поиск мест отключён: маршрут построить нельзя");
        }
        List<CatalogPlace> candidates = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (String interest : queryPhrases(request)) {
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
