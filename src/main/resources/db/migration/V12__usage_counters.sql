-- V12: Счётчики расходных операций (ТЗ 5.0, 12.11 НФТ-061, НФТ-046, 0.9).
-- Составной ключ (scope, subject_id, period_type, period_start, metric) по ТЗ 12.11.
-- scope: USER (личная квота) или TRIP (групповая квота чата).
-- period_type: MINUTE | DAY | MONTH; периоды считаются по UTC (НФТ-046).
-- metric: см. QuotaType; суффикс _RESERVE — резерв путешественника.
CREATE TABLE usage_counters (
    scope VARCHAR(20) NOT NULL,
    subject_id BIGINT NOT NULL,
    period_type VARCHAR(10) NOT NULL,
    period_start DATE NOT NULL,
    metric VARCHAR(40) NOT NULL,
    value INT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP NOT NULL,
    PRIMARY KEY (scope, subject_id, period_type, period_start, metric),
    CONSTRAINT chk_usage_scope CHECK (scope IN ('USER', 'TRIP')),
    CONSTRAINT chk_usage_period CHECK (period_type IN ('MINUTE', 'DAY', 'MONTH'))
);
