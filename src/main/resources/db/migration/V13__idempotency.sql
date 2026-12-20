-- V13: Идемпотентность генерации и чат-операций (ТЗ 5.0, 10.2, НФТ-017…023).
-- Уникальность (user_id, endpoint, idempotency_key); повтор с тем же телом
-- возвращает сохранённый результат, с другим телом — 409 IDEMPOTENCY_CONFLICT.
-- Срок хранения записей — не менее 24 часов (НФТ-023), чистка по expires_at.
CREATE TABLE idempotency_records (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    endpoint VARCHAR(200) NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status_code INT NOT NULL,
    response_body TEXT NULL,
    created_at TIMESTAMP NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_idempotency UNIQUE (user_id, endpoint, idempotency_key)
);
CREATE INDEX idx_idempotency_expires ON idempotency_records (expires_at);
