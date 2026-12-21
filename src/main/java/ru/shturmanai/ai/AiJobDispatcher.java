package ru.shturmanai.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** PostgreSQL, а не память JVM, является источником ожидающих задач. */
@Component
@ConditionalOnProperty(name = "app.generation.polling-enabled", havingValue = "true", matchIfMissing = true)
public class AiJobDispatcher {
    private final AiJobRunner runner;
    private final int localWorkers;

    public AiJobDispatcher(AiJobRunner runner, @Value("${app.generation.max-concurrent:2}") int localWorkers) {
        this.runner = runner;
        this.localWorkers = Math.max(1, localWorkers);
    }

    @Scheduled(fixedDelayString = "${app.generation.poll-interval-ms:1000}", initialDelay = 1000)
    public void dispatch() {
        for (int i = 0; i < localWorkers; i++) {
            try {
                runner.runNext();
            } catch (TaskRejectedException busy) {
                // Потоки заняты: задачи остаются в БД, квота и статус не меняются.
                return;
            }
        }
    }
}
