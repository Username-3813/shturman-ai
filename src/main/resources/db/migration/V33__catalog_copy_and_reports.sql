-- Геоданные города фиксируются в снимке, а не читаются из изменяемой поездки при копировании.
ALTER TABLE route_publications
    ADD COLUMN city_latitude NUMERIC(9,6),
    ADD COLUMN city_longitude NUMERIC(9,6),
    ADD COLUMN city_timezone VARCHAR(64),
    ADD CONSTRAINT publication_location_complete CHECK (
        (city_latitude IS NULL AND city_longitude IS NULL AND city_timezone IS NULL)
        OR (city_latitude IS NOT NULL AND city_longitude IS NOT NULL AND city_timezone IS NOT NULL
            AND city_latitude BETWEEN -90 AND 90 AND city_longitude BETWEEN -180 AND 180));
UPDATE route_publications p SET city_latitude=t.city_latitude,city_longitude=t.city_longitude,city_timezone=t.city_timezone
    FROM trips t WHERE t.id=p.source_trip_id AND t.version=p.source_route_version AND t.city=p.city
      AND t.city_latitude BETWEEN -90 AND 90 AND t.city_longitude BETWEEN -180 AND 180
      AND btrim(t.city_timezone)<>'';

-- Самостоятельная копия: удаление/отзыв оригинала не удаляет личную поездку.
-- Здесь нет private trip ID, автора, координат точек, заметок, цен, посещений.
CREATE TABLE trip_publication_templates (
    trip_id BIGINT PRIMARY KEY REFERENCES trips(id) ON DELETE CASCADE,
    publication_id UUID NOT NULL,
    city VARCHAR(255) NOT NULL,
    itinerary TEXT NOT NULL CHECK (char_length(itinerary) BETWEEN 2 AND 160000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE route_publication_reports (
    id UUID PRIMARY KEY,
    publication_id UUID NOT NULL REFERENCES route_publications(id) ON DELETE CASCADE,
    reporter_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reason VARCHAR(24) NOT NULL CHECK (reason IN ('PERSONAL_DATA','INACCURATE','INAPPROPRIATE','RIGHTS','OTHER')),
    details VARCHAR(500),
    status VARCHAR(16) NOT NULL CHECK (status IN ('OPEN','DISMISSED','HIDDEN')),
    created_at TIMESTAMPTZ NOT NULL,
    decided_at TIMESTAMPTZ,
    UNIQUE (reporter_id,publication_id),
    CHECK ((status='OPEN' AND decided_at IS NULL) OR (status<>'OPEN' AND decided_at IS NOT NULL))
);
CREATE INDEX idx_publication_reports_queue ON route_publication_reports(status,created_at,id);
CREATE INDEX idx_publication_reports_publication ON route_publication_reports(publication_id);
