package ru.shturmanai.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.shturmanai.service.AiJobService;

@Component
@ConditionalOnProperty(name = "app.generation.polling-enabled", havingValue = "true", matchIfMissing = true)
public class AiJobTimeoutScheduler {
    private static final Logger log = LoggerFactory.getLogger(AiJobTimeoutScheduler.class);
    private final AiJobService jobService;

    public AiJobTimeoutScheduler(AiJobService jobService) { this.jobService = jobService; }

    @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
    public void failStaleJobs() {
        for (var job : jobService.expiredCandidates()) {
            try {
                if (jobService.failExpired(job.getId(), job.getTripId())) {
                    log.info("Истёк срок задачи генерации {}", job.getId());
                }
            } catch (Exception e) {
                log.error("Не удалось закрыть задачу генерации {}: {}", job.getId(), e.getClass().getSimpleName());
            }
        }
    }
}
