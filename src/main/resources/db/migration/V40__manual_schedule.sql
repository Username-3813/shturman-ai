ALTER TABLE trips ADD COLUMN rest_days TEXT;
ALTER TABLE route_points ADD COLUMN fixed_time BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE route_points ADD COLUMN opening_windows TEXT;
ALTER TABLE route_points ADD CONSTRAINT ck_route_points_fixed_time
    CHECK (NOT fixed_time OR (start_time IS NOT NULL AND end_time IS NOT NULL AND end_time > start_time));
