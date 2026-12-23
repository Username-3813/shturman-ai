-- Одна durable-задача и одно актуальное уведомление на поездку.
-- Новое состояние не изменяет версию маршрута.
CREATE TABLE weather_monitors (
    trip_id BIGINT PRIMARY KEY REFERENCES trips(id) ON DELETE CASCADE,
    claim_id UUID NOT NULL UNIQUE,
    claim_version BIGINT NOT NULL,
    state VARCHAR(16) NOT NULL CHECK (state IN ('RUNNING','READY','INCOMPLETE','UNAVAILABLE','FAILED','LIMIT')),
    last_attempt_at TIMESTAMPTZ NOT NULL,
    lease_until TIMESTAMPTZ NOT NULL,
    next_check_at TIMESTAMPTZ NOT NULL,
    last_checked_at TIMESTAMPTZ,
    forecast_version BIGINT,
    forecast_at TIMESTAMPTZ,
    forecast_payload TEXT,
    alert_id UUID UNIQUE,
    alert_version BIGINT,
    alert_signature VARCHAR(64),
    alert_payload TEXT,
    alert_created_at TIMESTAMPTZ,
    alert_observed_at TIMESTAMPTZ,
    alert_read_at TIMESTAMPTZ,
    CHECK (lease_until >= last_attempt_at AND next_check_at > last_attempt_at),
    CHECK ((forecast_payload IS NULL AND forecast_at IS NULL AND forecast_version IS NULL)
        OR (forecast_payload IS NOT NULL AND forecast_at IS NOT NULL AND forecast_version IS NOT NULL)),
    CHECK ((alert_id IS NULL AND alert_version IS NULL AND alert_signature IS NULL AND alert_payload IS NULL
              AND alert_created_at IS NULL AND alert_observed_at IS NULL AND alert_read_at IS NULL)
        OR (alert_id IS NOT NULL AND alert_version IS NOT NULL AND alert_signature IS NOT NULL AND alert_payload IS NOT NULL
              AND alert_created_at IS NOT NULL AND alert_observed_at IS NOT NULL))
);
CREATE INDEX idx_weather_monitors_due ON weather_monitors(next_check_at);
CREATE INDEX idx_trips_weather_window ON trips(start_date,end_date) WHERE status IN ('READY','ACTIVE');
