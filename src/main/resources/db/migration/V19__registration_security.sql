-- Существующие аккаунты не считаются подтверждёнными без проверки владения адресом.
ALTER TABLE users ADD COLUMN email_verified_at TIMESTAMP NULL, ADD COLUMN last_risk_check_at TIMESTAMP NULL;

CREATE TABLE auth_attempts (
    id BIGSERIAL PRIMARY KEY,
    metric VARCHAR(50) NOT NULL,
    subject_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX idx_auth_attempts_window ON auth_attempts(metric,subject_hash,created_at);
CREATE INDEX idx_auth_attempts_expiry ON auth_attempts(created_at);

CREATE TABLE captcha_uses (
    token_hash VARCHAR(64) PRIMARY KEY,
    action VARCHAR(24) NOT NULL CHECK (action IN ('REGISTER','RISK_CHECK')),
    status VARCHAR(16) NOT NULL DEFAULT 'SENT' CHECK (status IN ('SENT','VERIFIED','CONSUMED')),
    verified_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE email_verifications (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);

-- Запреты касаются только расходных операций, просмотр существующих данных сохраняется.
CREATE TABLE account_restrictions (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    restriction_id UUID NOT NULL UNIQUE,
    state VARCHAR(24) NOT NULL CHECK (state IN ('CHALLENGE_REQUIRED','BLOCKED')),
    reason VARCHAR(500) NOT NULL,
    expires_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

ALTER TABLE provider_usage ADD COLUMN account_category VARCHAR(16) NOT NULL DEFAULT 'LEGACY'
    CHECK (account_category IN ('LEGACY','NEW','REGULAR'));
CREATE INDEX idx_provider_usage_category_period ON provider_usage(account_category,created_at);

ALTER TABLE service_switches DROP CONSTRAINT chk_service_switches_name;
ALTER TABLE service_switches ADD CONSTRAINT chk_service_switches_name CHECK
    (service IN ('AI','PLACES','GEOCODER','WEATHER','GENERATION','EXPORT_PDF','REGISTRATION'));
INSERT INTO service_switches(service,enabled,version,updated_at,reason)
    VALUES ('REGISTRATION',FALSE,1,clock_timestamp() AT TIME ZONE 'UTC','До подтверждения CAPTCHA и почтового сервиса');
