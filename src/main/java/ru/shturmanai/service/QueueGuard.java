package ru.shturmanai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.repository.AiGenerationJobRepository;

/**
 * Ограничение очереди генерации (ТЗ 5.0, 10.3, НФТ-059, КА-052).
 * Стартовый профиль общего сервера: два одновременных исполнителя,
 * до 20 ожидающих генераций. Проверка вместимости выполняется при приёме
 * задачи; при заполнении клиент получает 503 QUEUE_FULL с Retry-After
 * без расходного вызова и без списания квоты результата.
 */
@Service
public class QueueGuard {

    public static final int DEFAULT_MAX_CONCURRENT = 2;
    public static final int DEFAULT_MAX_WAITING = 20;

    private final AiGenerationJobRepository jobRepository;
    private final int maxConcurrent;
    private final int maxWaiting;

    public QueueGuard(AiGenerationJobRepository jobRepository,
                      @Value("${app.generation.max-concurrent:2}") int maxConcurrent,
                      @Value("${app.generation.max-waiting:20}") int maxWaiting) {
        this.jobRepository = jobRepository;
        this.maxConcurrent = Math.max(1, maxConcurrent);
        this.maxWaiting = Math.max(1, maxWaiting);
    }

    /**
     * Проверяет вместимость очереди. НФТ-059: ожидающих не больше maxWaiting,
     * исполняющихся не больше maxConcurrent (по всем поездкам всех пользователей).
     */
    public void checkCapacity() {
        long running = jobRepository.countByStatus(AiJobStatus.RUNNING);
        if (running >= maxConcurrent) {
            throw new BusinessRuleException(
                    "Очередь генерации заполнена: выполняется " + running + " из " + maxConcurrent
                            + ". Повтори позже");
        }
        long waiting = jobRepository.countByStatus(AiJobStatus.PENDING);
        if (waiting >= maxWaiting) {
            throw new BusinessRuleException(
                    "Очередь генерации заполнена: ожидают " + waiting + " из " + maxWaiting
                            + ". Повтори позже");
        }
    }

    /** Снимает задачу с учёта очереди после завершения или ошибки. */
    public void release(AiGenerationJob job) {
        // Учёт ведётся по статусу задачи; здесь только статистическое логирование
        if (job != null) {
            org.slf4j.LoggerFactory.getLogger(QueueGuard.class)
                    .debug("Задача {} вышла из очереди со статусом {}", job.getId(), job.getStatus());
        }
    }
}
