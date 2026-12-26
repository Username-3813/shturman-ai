-- Индексы ограниченных по периоду агрегатов OPS, без копирования личных данных.
CREATE INDEX idx_ops_users_created ON users(created_at);
CREATE INDEX idx_ops_users_verified ON users(email_verified_at) WHERE email_verified_at IS NOT NULL;
CREATE INDEX idx_ops_trips_created ON trips(created_at);
CREATE INDEX idx_ops_jobs_created ON ai_generation_jobs(created_at);
CREATE INDEX idx_ops_jobs_finished ON ai_generation_jobs(finished_at) WHERE finished_at IS NOT NULL;
CREATE INDEX idx_ops_chat_created ON chat_messages(created_at);
CREATE INDEX idx_ops_expenses_created ON expenses(created_at);
CREATE INDEX idx_ops_settings_history_version ON app_settings_history(key,version DESC,id DESC);

-- Поле аудита должно вмещать полное имя любой разрешённой настройки (до 100 символов).
ALTER TABLE audit_events ALTER COLUMN entity_id TYPE VARCHAR(100);
