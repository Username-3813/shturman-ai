-- Резерв результата действует и во время исполнения. Старым RUNNING без резерва не выдаём фиктивный возврат.
ALTER TABLE ai_generation_jobs DROP CONSTRAINT chk_ai_jobs_quota_reservation;
ALTER TABLE ai_generation_jobs ADD CONSTRAINT chk_ai_jobs_quota_reservation CHECK (
    (reserved_quota_day IS NULL AND reserved_quota_user_id IS NULL)
    OR (reserved_quota_day IS NOT NULL AND reserved_quota_user_id IS NOT NULL
        AND status IN ('PENDING','RUNNING') AND job_type = 'FULL'));
CREATE INDEX idx_ai_jobs_result_reservation ON ai_generation_jobs(reserved_quota_user_id,reserved_quota_day)
    WHERE reserved_quota_day IS NOT NULL;

CREATE OR REPLACE FUNCTION release_deleted_generation_reservation() RETURNS trigger AS $$
BEGIN
    IF OLD.status IN ('PENDING','RUNNING') AND OLD.reserved_quota_day IS NOT NULL THEN
        UPDATE usage_counters SET value = value - 1, updated_at = NOW()
        WHERE scope = 'USER' AND subject_id = OLD.reserved_quota_user_id AND period_type = 'DAY'
          AND period_start = OLD.reserved_quota_day AND metric = 'FULL_GENERATION' AND value > 0;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Missing generation result reservation for job %', OLD.id;
        END IF;
    END IF;
    RETURN OLD;
END;
$$ LANGUAGE plpgsql;

-- История V19: учитываем только сохранившиеся задачи; старый объединённый счётчик не пересчитываем.
INSERT INTO usage_counters(scope,subject_id,period_type,period_start,metric,value,updated_at)
SELECT 'USER',t.owner_id,'DAY',j.created_at::date,'FULL_GENERATION_ATTEMPTS',COUNT(*)::int,NOW()
FROM ai_generation_jobs j JOIN trips t ON t.id=j.trip_id
WHERE j.job_type='FULL'
GROUP BY t.owner_id,j.created_at::date ON CONFLICT DO NOTHING;

INSERT INTO usage_counters(scope,subject_id,period_type,period_start,metric,value,updated_at)
SELECT 'USER',t.owner_id,'DAY',j.created_at::date,'FULL_GENERATION_RESULTS',COUNT(*)::int,NOW()
FROM ai_generation_jobs j JOIN trips t ON t.id=j.trip_id
WHERE j.job_type='FULL' AND j.status IN ('SUCCEEDED','PARTIAL')
GROUP BY t.owner_id,j.created_at::date ON CONFLICT DO NOTHING;

-- Сессии V19 не содержат семейства и абсолютного срока. Отзываем их, не затрагивая данные поездок.
ALTER TABLE users ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0 CHECK (auth_version>=0);
ALTER TABLE refresh_tokens ADD COLUMN family_id UUID,
    ADD COLUMN family_expires_at TIMESTAMP,
    ADD COLUMN rotated_at TIMESTAMP;
UPDATE refresh_tokens SET family_id=gen_random_uuid(),family_expires_at=expires_at,revoked=TRUE;
ALTER TABLE refresh_tokens ALTER COLUMN family_id SET NOT NULL,
    ALTER COLUMN family_expires_at SET NOT NULL,
    ADD CONSTRAINT chk_refresh_absolute_expiry CHECK (expires_at<=family_expires_at);
CREATE UNIQUE INDEX uk_refresh_tokens_hash ON refresh_tokens(token_hash);
CREATE INDEX idx_refresh_family ON refresh_tokens(user_id,family_id) WHERE revoked=FALSE;

-- Одноразовые токены восстановления только для подтверждённой почты, привязаны к версии пароля.
CREATE TABLE password_resets (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    auth_version BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);
ALTER TABLE captcha_uses DROP CONSTRAINT captcha_uses_action_check;
ALTER TABLE captcha_uses ADD CONSTRAINT captcha_uses_action_check
    CHECK (action IN ('REGISTER','RISK_CHECK','PASSWORD_RESET'));
