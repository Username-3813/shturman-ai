-- Общий журнал внешних обращений. Денежные значения в целых копейках, время UTC (timestamptz).
-- Резерв создаётся в отдельной транзакции непосредственно перед отправкой, независимо от результата поездки.
CREATE TABLE provider_usage (
    id UUID PRIMARY KEY,
    provider VARCHAR(16) NOT NULL CHECK (provider IN ('AI','DGIS','WEATHER')),
    operation VARCHAR(32) NOT NULL CHECK (operation IN ('AI_COMPLETION','DGIS_PLACES','DGIS_GEOCODER','WEATHER_FORECAST')),
    user_id BIGINT NOT NULL,
    job_id BIGINT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('SENT','ESTIMATED','PENDING_RECONCILIATION','CONFIRMED')),
    bound_kopecks BIGINT NOT NULL CHECK (bound_kopecks >= 0),
    accounted_kopecks BIGINT NOT NULL CHECK (accounted_kopecks >= 0),
    tariff_reference VARCHAR(500) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    reconciled_by BIGINT NULL,
    reconciliation_reason VARCHAR(500) NULL
);
CREATE INDEX idx_provider_usage_period ON provider_usage (created_at);
CREATE INDEX idx_provider_usage_provider ON provider_usage (provider, created_at);
CREATE INDEX idx_provider_usage_user ON provider_usage (user_id, created_at);
CREATE INDEX idx_provider_usage_job ON provider_usage (job_id) WHERE job_id IS NOT NULL;
CREATE INDEX idx_provider_usage_uncertain ON provider_usage (created_at) WHERE status IN ('SENT','PENDING_RECONCILIATION');

-- Событие порога регистрируется однократно на область и период. Доступно OPS.
CREATE TABLE provider_budget_thresholds (
    scope VARCHAR(64) NOT NULL,
    period VARCHAR(8) NOT NULL CHECK (period IN ('DAY','MONTH','JOB')),
    period_key VARCHAR(40) NOT NULL,
    metric VARCHAR(16) NOT NULL CHECK (metric IN ('MONEY','REQUESTS')),
    threshold INT NOT NULL CHECK (threshold IN (50,75,90,100)),
    used BIGINT NOT NULL,
    limit_value BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (scope, period, period_key, metric, threshold)
);
