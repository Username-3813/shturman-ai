ALTER TABLE route_points
    ADD COLUMN pinned BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN manual_transport BOOLEAN NOT NULL DEFAULT FALSE;

-- Сохраняем до V24 изменённые пользователем точки и неподтверждённое происхождение старых правок.
-- У автоматически созданных и ещё не изменённых точек версия равна 0.
UPDATE route_points SET pinned = TRUE
WHERE version > 0 AND source IN ('AI','SERVER')
  AND NOT required_place AND NOT visited;
UPDATE route_points SET manual_transport = TRUE
WHERE transport_cost_source = 'MANUAL'
   OR (version > 0 AND order_index > 1 AND source IN ('AI','SERVER'));
