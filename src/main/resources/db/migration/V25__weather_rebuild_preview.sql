ALTER TABLE route_points ADD COLUMN exposure VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (exposure IN ('INDOOR','OUTDOOR','MIXED','UNKNOWN'));

-- Один актуальный снимок на поездку. До внешних обращений сохраняем CHECKING.
-- Неудача или потеря worker не разрешают немедленный повтор за новым ключом.
CREATE TABLE weather_rebuild_previews (
    trip_id BIGINT PRIMARY KEY REFERENCES trips(id) ON DELETE CASCADE,
    preview_id UUID NOT NULL UNIQUE,
    route_version BIGINT NOT NULL,
    state VARCHAR(16) NOT NULL CHECK(state IN ('CHECKING','READY','FAILED','CONFIRMED')),
    claimed_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    payload TEXT,
    job_id BIGINT REFERENCES ai_generation_jobs(id) ON DELETE SET NULL,
    CHECK (expires_at > claimed_at),
    CHECK (state NOT IN ('READY','CONFIRMED') OR payload IS NOT NULL)
);
