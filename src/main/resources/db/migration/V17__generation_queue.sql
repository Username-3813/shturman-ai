-- Очередь генерации: индекс FIFO, точный резерв пользовательской квоты до захвата.
-- Старые задачи не получают искусственный резерв: их расход уже учтён по старой логике.
ALTER TABLE ai_generation_jobs
    ADD COLUMN reserved_quota_day DATE NULL,
    ADD COLUMN reserved_quota_user_id BIGINT NULL,
    ADD CONSTRAINT chk_ai_jobs_quota_reservation CHECK (
        (reserved_quota_day IS NULL AND reserved_quota_user_id IS NULL)
        OR (reserved_quota_day IS NOT NULL AND reserved_quota_user_id IS NOT NULL
            AND status = 'PENDING' AND job_type = 'FULL'));
CREATE INDEX idx_ai_jobs_queue_pending ON ai_generation_jobs (created_at, id) WHERE status = 'PENDING';
CREATE INDEX idx_ai_jobs_running ON ai_generation_jobs (started_at, id) WHERE status = 'RUNNING';

-- При удалении поездки каскадное удаление ещё ожидающей задачи освобождает резерв.
CREATE FUNCTION release_deleted_generation_reservation() RETURNS trigger AS $$
BEGIN
    IF OLD.status = 'PENDING' AND OLD.reserved_quota_day IS NOT NULL THEN
        UPDATE usage_counters SET value = value - 1, updated_at = NOW()
        WHERE scope = 'USER' AND subject_id = OLD.reserved_quota_user_id AND period_type = 'DAY'
          AND period_start = OLD.reserved_quota_day AND metric = 'FULL_GENERATION' AND value > 0;
    END IF;
    RETURN OLD;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER trg_ai_job_release_on_delete BEFORE DELETE ON ai_generation_jobs
    FOR EACH ROW EXECUTE FUNCTION release_deleted_generation_reservation();
