package ru.shturmanai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.IdempotencyRecord;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.repository.IdempotencyRecordRepository;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Идемпотентность генерации и чат-операций (ТЗ 5.0, 10.2, НФТ-017…023).
 *
 * <ul>
 *   <li>запрос без обязательного ключа — HTTP 400 IDEMPOTENCY_KEY_REQUIRED (НФТ-022);</li>
 *   <li>повтор с тем же ключом и тем же телом возвращает сохранённый результат
 *       без нового списания квоты (НФТ-020, КА-016);</li>
 *   <li>повтор с тем же ключом и другим телом — HTTP 409 IDEMPOTENCY_CONFLICT (НФТ-021);</li>
 *   <li>срок хранения записей — 24 часа (НФТ-023); устаревшие записи чистятся лениво.</li>
 * </ul>
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final int MAX_KEY_LENGTH = 64;

    private final IdempotencyRecordRepository repository;
    private final JsonMapper jsonMapper;

    public IdempotencyService(IdempotencyRecordRepository repository, JsonMapper jsonMapper) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Выполняет операцию под защитой ключа идемпотентности.
     *
     * @param userId    идентификатор пользователя
     * @param endpoint  логический адрес операции (без tripId, чтобы ключ совпадал при повторах)
     * @param rawKey    значение заголовка Idempotency-Key
     * @param requestBody тело запроса для хеша (может быть null)
     * @param operation сама операция; возвращённый объект сериализуется как ответ
     * @return результат операции либо сохранённый результат повтора
     */
    @Transactional
    public <T> IdempotentResult<T> execute(Long userId, String endpoint, String rawKey,
                                           Object requestBody, Class<T> resultType, Supplier<T> operation) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new BadRequestException("Заголовок Idempotency-Key обязателен для этой операции");
        }
        String key = rawKey.trim();
        if (key.length() > MAX_KEY_LENGTH) {
            throw new BadRequestException("Заголовок Idempotency-Key длиннее 64 символов");
        }
        purgeExpired();

        String requestHash = sha256(jsonMapper.writeValueAsString(
                requestBody == null ? "" : requestBody));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Optional<IdempotencyRecord> existing =
                repository.findByUserIdAndEndpointAndIdempotencyKey(userId, endpoint, key);
        if (existing.isPresent()) {
            IdempotencyRecord record = existing.get();
            if (!record.getRequestHash().equals(requestHash)) {
                throw new ConflictException("Запрос с этим Idempotency-Key уже выполнялся с другим телом");
            }
            if (record.isAlive(now) && record.getResponseBody() != null) {
                // Повтор возвращает сохранённый результат без нового списания (НФТ-020)
                T value = jsonMapper.readValue(record.getResponseBody(), resultType);
                log.debug("Идемпотентный повтор {} ключом {} → сохранённый ответ", endpoint, key);
                return new IdempotentResult<>(value, record.getStatusCode(), true);
            }
            // Запись просрочена или не содержит ответа: выполняем операцию заново
        }

        T result = operation.get();
        String serialized = result == null ? null : jsonMapper.writeValueAsString(result);
        IdempotencyRecord record = new IdempotencyRecord();
        record.setUserId(userId);
        record.setEndpoint(endpoint);
        record.setIdempotencyKey(key);
        record.setRequestHash(requestHash);
        record.setStatusCode(200);
        record.setResponseBody(serialized);
        record.setExpiresAt(now.plusHours(24));
        try {
            repository.save(record);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Параллельный запрос уже записал ключ: проверяем, что тело совпадает
            IdempotencyRecord winner = repository
                    .findByUserIdAndEndpointAndIdempotencyKey(userId, endpoint, key)
                    .orElseThrow(() -> e);
            if (!winner.getRequestHash().equals(requestHash)) {
                throw new ConflictException("Запрос с этим Idempotency-Key уже выполнялся с другим телом");
            }
        }
        return new IdempotentResult<>(result, 200, false);
    }

    /**
     * Результат идемпотентной операции: replay=true означает, что вернулся
     * сохранённый ответ прежней операции.
     */
    public record IdempotentResult<T>(T value, int statusCode, boolean replay) {
    }

    /** Ленивая чистка просроченных записей (НФТ-023: срок хранения 24 часа). */
    private void purgeExpired() {
        try {
            long stale = repository.countByExpiresAtBefore(LocalDateTime.now(ZoneOffset.UTC));
            if (stale > 0) {
                repository.deleteByExpiresAtBefore(LocalDateTime.now(ZoneOffset.UTC));
                log.info("Удалено просроченных записей идемпотентности: {}", stale);
            }
        } catch (Exception e) {
            log.warn("Не удалось очистить идемпотентность: {}", e.getMessage());
        }
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    Objects.requireNonNullElse(value, "").getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }
}
