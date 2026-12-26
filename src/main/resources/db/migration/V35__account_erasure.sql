-- Stable identity prevents a deletion replay from deleting a different account after restore.
ALTER TABLE users ADD COLUMN account_identity UUID NOT NULL DEFAULT gen_random_uuid() UNIQUE;
CREATE TABLE account_deletion_journal (
    account_identity UUID PRIMARY KEY,
    account_id BIGINT NOT NULL CHECK(account_id>0),
    event_id UUID NOT NULL UNIQUE,
    deleted_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_account_deletion_id ON account_deletion_journal(account_id);
CREATE TABLE account_erasure_files (
    trip_id BIGINT NOT NULL CHECK(trip_id>0),
    export_id BIGINT NOT NULL CHECK(export_id>0),
    PRIMARY KEY(trip_id,export_id)
);
ALTER TABLE expenses ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE trip_members ALTER COLUMN created_by DROP NOT NULL;

-- Guards for tables without a user FK. Existing system/test subjects are retained;
-- an existing user row is locked against concurrent deletion before writing.
CREATE FUNCTION guard_deleted_subject() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE subject BIGINT;
BEGIN
    IF TG_TABLE_NAME='usage_counters' THEN
        IF NEW.scope<>'USER' THEN RETURN NEW; END IF;
        subject:=NEW.subject_id;
    ELSE
        subject:=NEW.user_id;
    END IF;
    PERFORM 1 FROM users WHERE id=subject FOR KEY SHARE;
    IF NOT FOUND AND EXISTS(SELECT 1 FROM account_deletion_journal WHERE account_id=subject) THEN
        RAISE EXCEPTION 'Deleted account' USING ERRCODE='23503';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER guard_erased_quota BEFORE INSERT OR UPDATE ON usage_counters
    FOR EACH ROW EXECUTE FUNCTION guard_deleted_subject();
CREATE TRIGGER guard_erased_idempotency BEFORE INSERT OR UPDATE ON idempotency_records
    FOR EACH ROW EXECUTE FUNCTION guard_deleted_subject();

CREATE FUNCTION sanitize_erased_audit_actor() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE subject BIGINT;
BEGIN
    IF NEW.actor_id IS NOT NULL THEN
        PERFORM 1 FROM users WHERE id=NEW.actor_id FOR KEY SHARE;
        IF NOT FOUND AND EXISTS(SELECT 1 FROM account_deletion_journal WHERE account_id=NEW.actor_id) THEN
            NEW.actor_id:=NULL;
            NEW.metadata:=NULL;
            NEW.correlation_id:=NULL;
        END IF;
    END IF;
    IF NEW.entity_type='USER' AND NEW.entity_id ~ '^[0-9]{1,18}$' THEN
        subject:=NEW.entity_id::bigint;
        PERFORM 1 FROM users WHERE id=subject FOR KEY SHARE;
        IF NOT FOUND AND EXISTS(SELECT 1 FROM account_deletion_journal WHERE account_id=subject) THEN
            NEW.entity_id:='deleted';
            NEW.metadata:=NULL;
            NEW.correlation_id:=NULL;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER sanitize_erased_audit BEFORE INSERT ON audit_events
    FOR EACH ROW EXECUTE FUNCTION sanitize_erased_audit_actor();

-- The same deletion is used for online deletion and offline replay with workers stopped.
-- The caller supplies the identity read from the locked account, never an HTTP parameter.
CREATE FUNCTION erase_account(p_identity UUID,p_account BIGINT,p_event UUID,p_time TIMESTAMPTZ,
                              p_replay BOOLEAN DEFAULT FALSE) RETURNS BOOLEAN
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE current_id BIGINT; target_role TEXT; owned BIGINT[]; affected BIGINT[];
        previous account_deletion_journal%ROWTYPE;
BEGIN
    IF NOT pg_try_advisory_xact_lock(735104,2) OR NOT pg_try_advisory_xact_lock(735104,3) THEN
        RAISE EXCEPTION 'Concurrent account operation' USING ERRCODE='55P03';
    END IF;
    SELECT * INTO previous FROM account_deletion_journal WHERE account_identity=p_identity;
    IF FOUND THEN
        IF previous.account_id<>p_account OR previous.event_id<>p_event OR previous.deleted_at<>p_time THEN
            RAISE EXCEPTION 'Conflicting erasure event';
        END IF;
        RETURN FALSE;
    END IF;
    SELECT id,role INTO current_id,target_role FROM users
        WHERE account_identity=p_identity FOR UPDATE NOWAIT;
    IF NOT FOUND THEN
        IF NOT p_replay THEN RAISE EXCEPTION 'Account no longer exists'; END IF;
        -- Account did not exist in this backup. Never delete by numeric ID alone.
        INSERT INTO account_deletion_journal VALUES(p_identity,p_account,p_event,p_time);
        RETURN FALSE;
    END IF;
    IF current_id<>p_account OR target_role<>'USER' THEN
        RAISE EXCEPTION 'Account identity or role mismatch';
    END IF;

    SELECT ARRAY(SELECT id FROM trips WHERE owner_id=p_account ORDER BY id) INTO owned;
    SELECT ARRAY(SELECT id FROM trips WHERE id=ANY(owned)
        OR id IN(SELECT trip_id FROM trip_members WHERE user_id=p_account OR created_by=p_account)
        OR id IN(SELECT trip_id FROM chat_messages WHERE user_id=p_account)
        OR id IN(SELECT trip_id FROM expenses WHERE created_by=p_account)
        OR id IN(SELECT trip_id FROM export_files WHERE created_by=p_account)
        OR id IN(SELECT trip_id FROM invitations WHERE created_by=p_account OR used_by=p_account)
        OR id IN(SELECT trip_id FROM shared_links WHERE created_by=p_account)
        ORDER BY id) INTO affected;
    PERFORM id FROM trips WHERE id=ANY(affected) ORDER BY id FOR UPDATE NOWAIT;
    PERFORM id FROM export_files WHERE trip_id=ANY(owned) OR created_by=p_account ORDER BY id FOR UPDATE NOWAIT;
    PERFORM id FROM ai_generation_jobs WHERE trip_id=ANY(affected) ORDER BY id FOR UPDATE NOWAIT;
    IF NOT p_replay AND (
        EXISTS(SELECT 1 FROM export_files WHERE (trip_id=ANY(owned) OR created_by=p_account) AND status='PENDING')
        OR EXISTS(SELECT 1 FROM ai_generation_jobs WHERE trip_id=ANY(affected) AND status='RUNNING')
    ) THEN RAISE EXCEPTION 'Account operation still running' USING ERRCODE='55P03'; END IF;

    -- Keep financial totals in surviving trips, but remove attribution and free-text notes.
    UPDATE expenses SET created_by=NULL,note=NULL WHERE created_by=p_account;
    UPDATE expenses SET note=NULL WHERE chat_expense_proposal_id IN
        (SELECT id FROM chat_expense_proposals WHERE trip_id=ANY(affected));
    -- AI may have quoted an erased participant: remove derived answers too.
    -- Keep keys reserved so a previously paid chat request cannot run twice.
    UPDATE idempotency_records SET response_body=NULL
        WHERE endpoint='POST:/trips/chat/messages' AND response_body IS NOT NULL
        AND (CASE WHEN endpoint='POST:/trips/chat/messages' AND response_body IS NOT NULL
             THEN response_body::jsonb #>> '{userMessage,tripId}' END) IN
            (SELECT id::text FROM unnest(affected) AS ids(id));
    DELETE FROM chat_messages WHERE user_id=p_account OR
        (trip_id=ANY(affected) AND sender_type IN ('AI','SYSTEM'));
    UPDATE trip_members SET created_by=NULL WHERE created_by=p_account;
    DELETE FROM invitations WHERE created_by=p_account OR used_by=p_account;
    DELETE FROM shared_links WHERE created_by=p_account;

    -- Files are removed by a retryable worker after the DB transaction commits.
    INSERT INTO account_erasure_files(trip_id,export_id)
        SELECT trip_id,id FROM export_files WHERE trip_id=ANY(owned) OR created_by=p_account
        ON CONFLICT DO NOTHING;
    DELETE FROM export_files WHERE trip_id=ANY(owned) OR created_by=p_account;

    -- Global/provider accounting, tariff, status, timestamps and monetary figures stay intact.
    UPDATE provider_usage SET job_id=NULL,reconciliation_reason=NULL
        WHERE job_id IN(SELECT id FROM ai_generation_jobs WHERE trip_id=ANY(owned));
    UPDATE provider_usage SET user_id=0,reconciliation_reason=NULL WHERE user_id=p_account;
    UPDATE provider_usage SET reconciled_by=NULL,reconciliation_reason=NULL WHERE reconciled_by=p_account;
    DELETE FROM provider_budget_thresholds WHERE scope='USER:'||p_account
        OR scope IN(SELECT 'JOB:'||id FROM ai_generation_jobs WHERE trip_id=ANY(owned));

    -- Preserve administrative history, not identifying metadata.
    UPDATE audit_events SET actor_id=CASE WHEN actor_id=p_account THEN NULL ELSE actor_id END,
        entity_id=CASE WHEN (entity_type='USER' AND entity_id=p_account::text)
            OR (entity_type='TRIP' AND entity_id IN(SELECT id::text FROM unnest(owned) AS ids(id)))
            OR (entity_type='PUBLICATION' AND entity_id IN(SELECT id::text FROM route_publications WHERE source_trip_id=ANY(owned)))
            THEN 'deleted' ELSE entity_id END,
        correlation_id=NULL,metadata=NULL
        WHERE actor_id=p_account OR (entity_type='USER' AND entity_id=p_account::text)
        OR (metadata::jsonb ->> 'memberUserId')=p_account::text
        OR (entity_type='TRIP' AND entity_id IN(SELECT id::text FROM unnest(affected) AS ids(id)))
        OR (entity_type='PUBLICATION' AND entity_id IN(SELECT id::text FROM route_publications WHERE source_trip_id=ANY(owned)));
    UPDATE app_settings SET updated_by=NULL,reason=NULL WHERE updated_by=p_account;
    UPDATE app_settings_history SET changed_by=NULL,reason=NULL WHERE changed_by=p_account;
    UPDATE service_switches SET updated_by=NULL,reason=NULL WHERE updated_by=p_account;

    DELETE FROM trips WHERE id=ANY(owned);
    -- Cascade releases outstanding generation reservations before counters are erased.
    DELETE FROM usage_counters WHERE (scope='USER' AND subject_id=p_account)
        OR (scope='TRIP' AND subject_id=ANY(owned));
    DELETE FROM idempotency_records WHERE user_id=p_account;
    DELETE FROM users WHERE id=p_account AND account_identity=p_identity;
    INSERT INTO account_deletion_journal VALUES(p_identity,p_account,p_event,p_time);
    RETURN TRUE;
END;
$$;
