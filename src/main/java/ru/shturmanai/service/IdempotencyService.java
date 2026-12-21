package ru.shturmanai.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ru.shturmanai.entity.IdempotencyRecord;
import ru.shturmanai.exception.IdempotencyException;
import ru.shturmanai.repository.IdempotencyRecordRepository;
import tools.jackson.databind.json.JsonMapper;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicBoolean;

/** Идемпотентность с блокировкой ключа до операции, общей для всех экземпляров PostgreSQL. */
@Service
public class IdempotencyService {
    private final IdempotencyRecordRepository repository;
    private final JsonMapper jsonMapper;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public IdempotencyService(IdempotencyRecordRepository repository, JsonMapper jsonMapper,
                              JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Для операций, состоящих только из записи в БД: приём задачи и сохранение ответа атомарны. */
    @Transactional
    public <T> IdempotentResult<T> execute(Long userId, String endpoint, String rawKey,
                                           Object requestBody, Class<T> resultType, int statusCode,
                                           Supplier<T> operation) {
        String key = validateKey(rawKey);
        String hash = requestHash(requestBody);
        lock(userId, endpoint, key);
        IdempotencyRecord record = findOrCreate(userId, endpoint, key, hash);
        if (record.getId() != null) return replay(record, resultType);
        T result = operation.get();
        saveResult(record, result, statusCode);
        return new IdempotentResult<>(result, statusCode, false);
    }

    /**
     * Для операций с внешним вызовом: сначала фиксируем намерение, потом выполняем операцию.
     * Если ответ потерян, тот же ключ не запускает неизвестно оплаченный вызов повторно.
     * По окончании 24 часов ключ истекает. Сверка спорных расходов относится к отдельному учёту API.
     */
    public <T> IdempotentResult<T> executeExternal(Long userId, String endpoint, String rawKey,
                                                   Object requestBody, Class<T> resultType,
                                                   Function<Runnable, T> operation) {
        String key = validateKey(rawKey);
        String hash = requestHash(requestBody);
        Claim<T> claim = Objects.requireNonNull(transactions.execute(status -> {
            lock(userId, endpoint, key);
            IdempotencyRecord record = findOrCreate(userId, endpoint, key, hash);
            if (record.getId() != null) return new Claim<>(null, replay(record, resultType));
            record.setStatusCode(202);
            return new Claim<T>(repository.saveAndFlush(record).getId(), null);
        }));
        if (claim.replay() != null) return claim.replay();
        AtomicBoolean externalStarted = new AtomicBoolean(false);
        try {
            // Существующие операции чата остаются одной транзакцией. Намерение уже сохранено отдельно.
            return Objects.requireNonNull(transactions.execute(status -> {
                T result = operation.apply(() -> externalStarted.set(true));
                IdempotencyRecord record = repository.findById(claim.recordId()).orElseThrow();
                saveResult(record, result, 200);
                return new IdempotentResult<>(result, 200, false);
            }));
        } catch (RuntimeException failure) {
            // Если до отправки не дошли (например, исчерпана квота), безопасно освободить ключ.
            // При сбое учёта сохраняем ключ: запрет повторного вызова важнее доступности.
            if (!externalStarted.get()) {
                try {
                    transactions.executeWithoutResult(status -> {
                        lock(userId, endpoint, key);
                        repository.findById(claim.recordId()).ifPresent(repository::delete);
                    });
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
    }

    private IdempotencyRecord findOrCreate(Long userId, String endpoint, String key, String hash) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        repository.deleteExpiredForKey(userId, endpoint, key, now);
        IdempotencyRecord current = repository.findByUserIdAndEndpointAndIdempotencyKey(userId, endpoint, key)
                .orElse(null);
        if (current != null) {
            if (!current.getRequestHash().equals(hash)) {
                throw new IdempotencyException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                        "Этот ключ уже использован для другого запроса");
            }
            return current;
        }
        IdempotencyRecord record = new IdempotencyRecord();
        record.setUserId(userId);
        record.setEndpoint(endpoint);
        record.setIdempotencyKey(key);
        record.setRequestHash(hash);
        record.setExpiresAt(now.plusHours(24));
        return record;
    }

    private <T> IdempotentResult<T> replay(IdempotencyRecord record, Class<T> type) {
        if (record.getResponseBody() == null) {
            throw new IdempotencyException(HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS",
                    "Запрос уже принят, выполняется или его результат не подтверждён. Повторный внешний вызов запрещён");
        }
        return new IdempotentResult<>(jsonMapper.readValue(record.getResponseBody(), type), record.getStatusCode(), true);
    }

    private void saveResult(IdempotencyRecord record, Object result, int statusCode) {
        record.setResponseBody(jsonMapper.writeValueAsString(Objects.requireNonNull(result)));
        record.setStatusCode(statusCode);
        record.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusHours(24));
        repository.saveAndFlush(record);
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000)
    @Transactional
    public void cleanupExpired() {
        repository.deleteAllExpired(LocalDateTime.now(ZoneOffset.UTC));
    }

    private void lock(Long userId, String endpoint, String key) {
        long lockKey = ByteBuffer.wrap(digest(jsonMapper.writeValueAsString(new LockIdentity(userId, endpoint, key))))
                .getLong();
        jdbc.query("SELECT pg_advisory_xact_lock(?)", ps -> ps.setLong(1, lockKey), rs -> { });
    }

    private String requestHash(Object requestBody) { return sha256(jsonMapper.writeValueAsString(requestBody)); }

    static String validateKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new IdempotencyException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
                    "Заголовок Idempotency-Key обязателен");
        }
        String key = rawKey.trim();
        try {
            if (!UUID.fromString(key).toString().equalsIgnoreCase(key)) throw new IllegalArgumentException();
            return key.toLowerCase(java.util.Locale.ROOT);
        } catch (IllegalArgumentException ex) {
            throw new IdempotencyException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_INVALID",
                    "Idempotency-Key должен быть UUID");
        }
    }

    static String sha256(String value) { return HexFormat.of().formatHex(digest(value)); }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    public record TargetRequest(Long tripId, Object body) { }
    private record LockIdentity(Long userId, String endpoint, String key) { }
    private record Claim<T>(Long recordId, IdempotentResult<T> replay) { }
    public record IdempotentResult<T>(T value, int statusCode, boolean replay) { }
}
