-- Отдельная, добровольно заполняемая память. Никакого извлечения из истории чатов.
CREATE TABLE traveler_profiles (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    revision UUID NOT NULL UNIQUE,
    preferences TEXT NOT NULL CHECK(char_length(preferences) BETWEEN 2 AND 8192),
    consent_version VARCHAR(16) NOT NULL,
    consented_at TIMESTAMPTZ NOT NULL,
    allow_ai BOOLEAN NOT NULL DEFAULT FALSE,
    ai_consented_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK(allow_ai = (ai_consented_at IS NOT NULL)),
    CHECK(updated_at >= consented_at)
);
