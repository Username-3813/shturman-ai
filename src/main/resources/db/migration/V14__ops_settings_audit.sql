-- V14: Версионированные настройки, аварийные выключатели и аудит
-- (ТЗ 5.0: раздел 12.11 ServiceSwitch/AuditEvent, «Настройки хранятся с версиями»,
-- «аварийная блокировка действует немедленно»).
CREATE TABLE app_settings (
    key VARCHAR(100) PRIMARY KEY,
    value TEXT NOT NULL,
    value_type VARCHAR(10) NOT NULL DEFAULT 'STRING',
    version BIGINT NOT NULL DEFAULT 1,
    updated_by BIGINT NULL,
    updated_at TIMESTAMP NOT NULL,
    reason VARCHAR(500) NULL,
    CONSTRAINT fk_app_settings_user FOREIGN KEY (updated_by) REFERENCES users (id),
    CONSTRAINT chk_app_settings_type CHECK (value_type IN ('STRING', 'INT', 'DECIMAL', 'BOOL'))
);

CREATE TABLE app_settings_history (
    id BIGSERIAL PRIMARY KEY,
    key VARCHAR(100) NOT NULL,
    old_value TEXT NULL,
    new_value TEXT NOT NULL,
    version BIGINT NOT NULL,
    changed_by BIGINT NULL,
    changed_at TIMESTAMP NOT NULL,
    reason VARCHAR(500) NULL,
    CONSTRAINT fk_app_settings_history_user FOREIGN KEY (changed_by) REFERENCES users (id)
);
CREATE INDEX idx_app_settings_history_key ON app_settings_history (key);

CREATE TABLE service_switches (
    service VARCHAR(50) PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 1,
    updated_by BIGINT NULL,
    updated_at TIMESTAMP NOT NULL,
    reason VARCHAR(500) NULL,
    CONSTRAINT chk_service_switches_name CHECK (
        service IN ('AI', 'PLACES', 'GEOCODER', 'WEATHER', 'GENERATION', 'EXPORT_PDF'))
);

-- Стартовое состояние: все сервисы включены (аварийное отключение — через OPS-панель)
INSERT INTO service_switches (service, enabled, version, updated_at) VALUES
    ('AI', TRUE, 1, NOW()),
    ('PLACES', TRUE, 1, NOW()),
    ('GEOCODER', TRUE, 1, NOW()),
    ('WEATHER', TRUE, 1, NOW()),
    ('GENERATION', TRUE, 1, NOW()),
    ('EXPORT_PDF', TRUE, 1, NOW());

CREATE TABLE audit_events (
    id BIGSERIAL PRIMARY KEY,
    actor_id BIGINT NULL,
    actor_type VARCHAR(20) NOT NULL DEFAULT 'USER',
    event_type VARCHAR(60) NOT NULL,
    entity_type VARCHAR(40) NOT NULL,
    entity_id VARCHAR(64) NOT NULL,
    correlation_id VARCHAR(64) NULL,
    metadata TEXT NULL,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT chk_audit_actor_type CHECK (actor_type IN ('USER', 'OPS', 'SYSTEM'))
);
CREATE INDEX idx_audit_created ON audit_events (created_at);
CREATE INDEX idx_audit_entity ON audit_events (entity_type, entity_id);
