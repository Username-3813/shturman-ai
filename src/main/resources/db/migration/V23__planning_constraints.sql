ALTER TABLE trips
    ADD COLUMN arrival_time TIME,
    ADD COLUMN departure_time TIME,
    ADD COLUMN max_daily_walking_km INT NOT NULL DEFAULT 10 CHECK (max_daily_walking_km BETWEEN 1 AND 50),
    ADD CONSTRAINT chk_trip_one_day_times CHECK (
        start_date <> end_date OR arrival_time IS NULL OR departure_time IS NULL OR arrival_time < departure_time
    );

ALTER TABLE route_points
    ADD COLUMN required_place BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN visited BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN opening_hours_checked BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_route_points_checked_hours CHECK (
        NOT opening_hours_checked OR (dgis_id IS NOT NULL AND catalog_verified_at IS NOT NULL
            AND start_time IS NOT NULL AND end_time IS NOT NULL)
    ),
    ADD CONSTRAINT chk_route_points_flags CHECK (
        NOT (required_place OR visited) OR dgis_id IS NOT NULL
    );

CREATE INDEX idx_route_points_visited_dgis ON route_points(dgis_id) WHERE visited;
