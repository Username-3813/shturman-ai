-- V48: отдельная свежесть графика и аренда исполнителя.
ALTER TABLE route_points ADD COLUMN opening_hours_verified_at TIMESTAMP;
UPDATE route_points SET opening_hours_verified_at = catalog_verified_at
 WHERE opening_windows IS NOT NULL AND opening_hours_checked AND catalog_verified_at IS NOT NULL;

ALTER TABLE ai_generation_jobs ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE ai_generation_jobs ADD COLUMN lease_expires_at TIMESTAMP;
ALTER TABLE ai_generation_jobs ADD COLUMN next_attempt_at TIMESTAMP;
UPDATE ai_generation_jobs SET attempt_count=1 WHERE started_at IS NOT NULL;
-- Старые RUNNING-задачи не переисполняем при обновлении: исходный срок остаётся в силе.
UPDATE ai_generation_jobs SET lease_expires_at=started_at+interval '10 minutes'
 WHERE status='RUNNING' AND started_at IS NOT NULL;
ALTER TABLE ai_generation_jobs ADD CONSTRAINT chk_ai_job_attempt_count CHECK (attempt_count>=0);
CREATE INDEX idx_ai_job_lease ON ai_generation_jobs(lease_expires_at) WHERE status='RUNNING';
CREATE INDEX idx_ai_job_retry ON ai_generation_jobs(next_attempt_at,created_at,id) WHERE status='PENDING';
