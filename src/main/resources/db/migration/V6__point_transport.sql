-- V6: Транспорт между точками маршрута (предлагает нейросеть при генерации).
-- Транспорт хранится как характеристика переезда от предыдущей точки к этой.
-- PostgreSQL не поддерживает AFTER — порядок колонок не важен.
ALTER TABLE route_points
    ADD COLUMN transport_mode VARCHAR(20) NULL,
    ADD COLUMN transport_minutes INT NULL,
    ADD COLUMN transport_cost NUMERIC(12,2) NULL,
    ADD COLUMN transport_note VARCHAR(255) NULL;
