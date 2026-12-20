-- V6: Транспорт между точками маршрута (предлагает нейросеть при генерации).
-- Транспорт хранится как характеристика переезда от предыдущей точки к этой.
ALTER TABLE route_points
    ADD COLUMN transport_mode VARCHAR(20) NULL AFTER duration_minutes,
    ADD COLUMN transport_minutes INT NULL AFTER transport_mode,
    ADD COLUMN transport_cost DECIMAL(12,2) NULL AFTER transport_minutes,
    ADD COLUMN transport_note VARCHAR(255) NULL AFTER transport_cost;
