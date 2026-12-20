-- V10: Совместные поездки (ТЗ 5.0, раздел 0.7, 12.13):
-- участники с ролями и приглашения с одноразовым хешированным токеном.
-- Владелец один (uk_trip_members_owner); участник — только просмотр и общий чат.
CREATE TABLE trip_members (
    id BIGSERIAL PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'PARTICIPANT',
    created_at TIMESTAMP NOT NULL,
    created_by BIGINT NOT NULL,
    CONSTRAINT fk_trip_members_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_trip_members_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_trip_members_creator FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT uk_trip_members UNIQUE (trip_id, user_id),
    CONSTRAINT uk_trip_members_owner UNIQUE (trip_id, role)
);

CREATE TABLE invitations (
    id BIGSERIAL PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    used_at TIMESTAMP NULL,
    used_by BIGINT NULL,
    revoked_at TIMESTAMP NULL,
    CONSTRAINT fk_invitations_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_invitations_creator FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT fk_invitations_used_by FOREIGN KEY (used_by) REFERENCES users (id),
    CONSTRAINT uk_invitations_token UNIQUE (token_hash)
);
CREATE INDEX idx_invitations_trip ON invitations (trip_id);

-- Секрет TOTP для OPS-доступа (НФТ-007): base32-секрет, заполняется вручную из окружения
ALTER TABLE users ADD COLUMN ops_totp_secret VARCHAR(64) NULL;
