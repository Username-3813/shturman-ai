-- У каждого участника только одно добровольно опубликованное предложение в данной поездке.
-- Выход, исключение и удаление аккаунта удаляют предложение вместе с членством.
CREATE TABLE trip_group_interests (
    member_id BIGINT PRIMARY KEY REFERENCES trip_members(id) ON DELETE CASCADE,
    revision UUID NOT NULL UNIQUE,
    selection TEXT NOT NULL CHECK(char_length(selection) BETWEEN 2 AND 4096),
    updated_at TIMESTAMPTZ NOT NULL
);

-- Один текущий сигнал на членство. Данные прежней поездки до вступления не выдаются.
CREATE TABLE trip_route_notifications (
    member_id BIGINT PRIMARY KEY REFERENCES trip_members(id) ON DELETE CASCADE,
    event_id UUID NOT NULL UNIQUE,
    change_tx BIGINT NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    read_at TIMESTAMPTZ
);

-- Изменение плана и сигнал фиксируются в той же транзакции.
-- Даже если изменено много точек, участник получает один новый сигнал на транзакцию.
CREATE FUNCTION notify_trip_route_change() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE affected_trip BIGINT;
BEGIN
    IF TG_OP='UPDATE' AND TG_TABLE_NAME<>'trips' THEN
        IF (to_jsonb(NEW)-ARRAY['created_at','updated_at','version']) =
           (to_jsonb(OLD)-ARRAY['created_at','updated_at','version']) THEN
            RETURN NULL;
        END IF;
    END IF;
    IF TG_TABLE_NAME='trips' THEN
        affected_trip:=NEW.id;
    ELSIF TG_TABLE_NAME='day_plans' THEN
        IF TG_OP='DELETE' THEN affected_trip:=OLD.trip_id;
        ELSE affected_trip:=NEW.trip_id;
        END IF;
    ELSE
        IF TG_OP='DELETE' THEN
            SELECT trip_id INTO affected_trip FROM day_plans WHERE id=OLD.day_plan_id;
        ELSE
            SELECT trip_id INTO affected_trip FROM day_plans WHERE id=NEW.day_plan_id;
        END IF;
    END IF;
    -- При каскадном удалении дня его собственный триггер отвечает за сигнал;
    -- при удалении всей поездки действительной строки trips уже нет.
    IF affected_trip IS NOT NULL THEN
        INSERT INTO trip_route_notifications AS n(member_id,event_id,change_tx,changed_at)
        SELECT m.id,gen_random_uuid(),txid_current(),clock_timestamp()
        FROM trip_members m JOIN trips t ON t.id=m.trip_id
        WHERE m.trip_id=affected_trip AND m.role='PARTICIPANT' AND m.user_id<>t.owner_id
        ON CONFLICT(member_id) DO UPDATE SET event_id=excluded.event_id,change_tx=excluded.change_tx,
            changed_at=excluded.changed_at,read_at=NULL
        WHERE n.change_tx<>excluded.change_tx;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER notify_route_points AFTER INSERT OR UPDATE OR DELETE ON route_points
FOR EACH ROW EXECUTE FUNCTION notify_trip_route_change();

CREATE TRIGGER notify_day_plans AFTER INSERT OR UPDATE OR DELETE ON day_plans
FOR EACH ROW EXECUTE FUNCTION notify_trip_route_change();

CREATE TRIGGER notify_trip_settings AFTER UPDATE ON trips
FOR EACH ROW WHEN (
    ROW(OLD.title,OLD.city,OLD.city_latitude,OLD.city_longitude,OLD.city_timezone,OLD.start_date,OLD.end_date,
        OLD.arrival_time,OLD.departure_time,OLD.people_count,OLD.adults_count,OLD.children_count,OLD.budget,
        OLD.currency,OLD.pace,OLD.transport_preference,OLD.pace_settings,COALESCE(NULLIF(btrim(OLD.interests), ''), '[]'),OLD.max_daily_walking_km)
    IS DISTINCT FROM
    ROW(NEW.title,NEW.city,NEW.city_latitude,NEW.city_longitude,NEW.city_timezone,NEW.start_date,NEW.end_date,
        NEW.arrival_time,NEW.departure_time,NEW.people_count,NEW.adults_count,NEW.children_count,NEW.budget,
        NEW.currency,NEW.pace,NEW.transport_preference,NEW.pace_settings,COALESCE(NULLIF(btrim(NEW.interests), ''), '[]'),NEW.max_daily_walking_km)
)
EXECUTE FUNCTION notify_trip_route_change();
