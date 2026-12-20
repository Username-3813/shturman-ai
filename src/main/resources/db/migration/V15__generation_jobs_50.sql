-- V15: Задачи генерации по ТЗ 5.0 (12.12): тип задачи, режим подбора,
-- ожидаемая версия маршрута (ГТ-039, КА-033) и correlation ID (НФТ-038).
ALTER TABLE ai_generation_jobs
    ADD COLUMN job_type VARCHAR(20) NOT NULL DEFAULT 'FULL',
    ADD COLUMN selection_mode VARCHAR(20) NULL,
    ADD COLUMN expected_route_version BIGINT NULL,
    ADD COLUMN correlation_id VARCHAR(64) NULL,
    ADD CONSTRAINT chk_ai_jobs_job_type CHECK (job_type IN ('FULL', 'PARTIAL')),
    ADD CONSTRAINT chk_ai_jobs_selection_mode CHECK (
        selection_mode IS NULL OR selection_mode IN ('AI', 'SERVER_RULES'));
