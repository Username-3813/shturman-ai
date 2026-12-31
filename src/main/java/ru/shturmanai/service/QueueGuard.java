package ru.shturmanai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.exception.QueueFullException;
import ru.shturmanai.repository.AiGenerationJobRepository;

/** Общая очередь PostgreSQL. Приём и захват сериализованы одной транзакционной блокировкой. */
@Service
public class QueueGuard {
    private final AiGenerationJobRepository jobRepository;
    private final JdbcTemplate jdbc;
    private final int maxConcurrent;
    private final int maxWaiting;

    public QueueGuard(AiGenerationJobRepository jobRepository, JdbcTemplate jdbc,
                      @Value("${app.generation.max-concurrent:2}") int maxConcurrent,
                      @Value("${app.generation.max-waiting:20}") int maxWaiting) {
        this.jobRepository = jobRepository;
        this.jdbc = jdbc;
        this.maxConcurrent = Math.max(1, maxConcurrent);
        this.maxWaiting = Math.max(1, maxWaiting);
    }

    // Двухкомпонентный ключ выделен очереди и не пересекается с bigint-ключами идемпотентности.
    // JdbcTemplate использует соединение текущей JPA-транзакции.
    private void lockQueue() {
        jdbc.query("SELECT pg_advisory_xact_lock(735104, 1)", rs -> { });
    }

    /** Занятые исполнители не уменьшают допустимое число ожидающих задач. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkCapacity() {
        lockQueue();
        if (jobRepository.countByStatus(AiJobStatus.PENDING) >= maxWaiting) {
            throw new QueueFullException(5);
        }
    }

    /** Recovery follows the same lock order as claim/admission and never overfills waiting slots. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasRecoverySlot(){
        lockQueue();
        return jobRepository.countByStatus(AiJobStatus.PENDING)<maxWaiting;
    }

    /** Блокировка удерживается до фиксации перехода задачи в RUNNING. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasWorkerSlot() {
        lockQueue();
        return jobRepository.countByStatus(AiJobStatus.RUNNING) < maxConcurrent;
    }
}
