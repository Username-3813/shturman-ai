-- Приватные записи владельца о внешних билетах/бронированиях.
-- NULL означает отсутствие брони; прежние поездки не получают новые ограничения.
ALTER TABLE route_points ADD COLUMN visit_booking TEXT;
ALTER TABLE route_points ADD COLUMN leg_booking TEXT;
ALTER TABLE trips ADD COLUMN logistics_bookings TEXT;
