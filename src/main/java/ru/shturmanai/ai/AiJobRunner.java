package ru.shturmanai.ai;

import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.service.AiJobService;
import ru.shturmanai.service.ItineraryApplyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

@Component
public class AiJobRunner {

    private static final Logger log = LoggerFactory.getLogger(AiJobRunner.class);

    private final AiJobService jobService;
    private final ItineraryApplyService applyService;
    private final AiClient aiClient;
    private final JsonMapper jsonMapper;

    public AiJobRunner(AiJobService jobService,
                       ItineraryApplyService applyService,
                       AiClient aiClient,
                       JsonMapper jsonMapper) {
        this.jobService = jobService;
        this.applyService = applyService;
        this.aiClient = aiClient;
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
            raw = aiClient.generateRoute(request).rawResponse();
            applyService.apply(jobId, raw);
            log.info("Задача генерации {} обработана", jobId);
        } catch (ExternalServiceException e) {
            log.warn("Задача генерации {}: AI недоступен: {}", jobId, e.getMessage());
            jobService.fail(jobId, e.getMessage());
        } catch (Exception e) {
            log.error("Задача генерации {} завершилась ошибкой", jobId, e);
            jobService.fail(jobId, "Внутренняя ошибка генерации маршрута", raw);
        }
    }
}