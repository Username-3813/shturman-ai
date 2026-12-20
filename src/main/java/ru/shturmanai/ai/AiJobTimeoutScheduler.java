package ru.shturmanai.ai;

import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.service.AiJobService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Component
public class AiJobTimeoutScheduler {

    private static final Logger log = LoggerFactory.getLogger(AiJobTimeoutScheduler.class);
    private static final List<AiJobStatus> ACTIVE = List.of(AiJobStatus.PENDING, AiJobStatus.RUNNING);

    private final AiGenerationJobRepository jobRepository;
    private final AiJobService jobService;
    private final long timeoutSeconds;

    public AiJobTimeoutScheduler(AiGenerationJobRepository jobRepository,
                                 AiJobService jobService,
                                 @Value("${app.ai.job-timeout-seconds}") long timeoutSeconds) {
        this.jobRepository = jobRepository;
        this.jobService = jobService;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void failStaleJobs() {
        LocalDateTime threshold = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(timeoutSeconds);
        List<AiGenerationJob> stale = jobRepository.findByStatusInAndCreatedAtBefore(ACTIVE, threshold);

        int closed = 0;
        for (AiGenerationJob job : stale) {
            try {
                if (jobService.failStale(job.getId(), job.getTripId(),
                        "Превышено время ожидания генерации (timeout)")) {
                    closed++;
                }
            } catch (Exception e) {
                log.error("Не удалось закрыть зависшую задачу генерации {}", job.getId(), e);
            }
        }
        if (closed > 0) {
            log.warn("Закрыто зависших задач генерации: {}", closed);
        }
    }
}