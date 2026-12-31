-- Одна подготовка поездки на аккаунт. Исходный текст чата не хранится.
CREATE TABLE trip_preparations (
    owner_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    id UUID NOT NULL UNIQUE,
    revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
    state VARCHAR(16) NOT NULL CHECK (state IN ('OPEN','CREATED','CANCELLED')),
    payload TEXT NOT NULL CHECK (char_length(payload) <= 16000),
    created_trip_id BIGINT REFERENCES trips(id) ON DELETE SET NULL,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_trip_preparations_expiry ON trip_preparations(expires_at);

-- Подтверждённые владельцем подсказки для поиска, не факты о местах.
ALTER TABLE trips ADD COLUMN search_hints TEXT;
