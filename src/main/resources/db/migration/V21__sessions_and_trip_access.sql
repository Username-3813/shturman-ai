-- V20 refresh values were exposed to JavaScript. Revoke them once before switching to cookie-only.
UPDATE refresh_tokens SET revoked=TRUE WHERE revoked=FALSE;

-- Один активный refresh на семейство. История ротаций нужна до абсолютного срока.
CREATE UNIQUE INDEX uk_refresh_active_family ON refresh_tokens(user_id,family_id) WHERE revoked=FALSE;
CREATE INDEX idx_refresh_family_expiry ON refresh_tokens(family_expires_at);

-- V10 by mistake restricted every role to one row, preventing a second participant.
-- The trip itself is the authoritative owner record.
ALTER TABLE trip_members DROP CONSTRAINT uk_trip_members_owner;
UPDATE trip_members m SET role=CASE WHEN m.user_id=t.owner_id THEN 'OWNER' ELSE 'PARTICIPANT' END
FROM trips t WHERE t.id=m.trip_id;
ALTER TABLE trip_members ADD CONSTRAINT chk_trip_member_role CHECK (role IN ('OWNER','PARTICIPANT'));
CREATE UNIQUE INDEX uk_trip_members_owner ON trip_members(trip_id) WHERE role='OWNER';
