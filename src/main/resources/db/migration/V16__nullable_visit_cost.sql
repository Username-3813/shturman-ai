-- Исторические нули сохраняем: источник их появления неизвестен.
ALTER TABLE route_points
    ALTER COLUMN cost_estimate DROP NOT NULL,
    ALTER COLUMN cost_estimate DROP DEFAULT;
