-- V5: Удаляем старые TRANSPORT-точки (AI больше не генерирует транспорт)
DELETE FROM route_points WHERE type = 'TRANSPORT';