-- V9: Параметры поездки по ТЗ 5.0 (раздел 12.2, 0.2–0.4):
-- состав группы взрослые/дети (ФТ-065, ГТ-054), валюта (ФТ-007),
-- четыре режима темпа (0.4, ГТ-050) и предпочтительный транспорт (ФТ-011).
ALTER TABLE trips
    ADD COLUMN adults_count INT NOT NULL DEFAULT 1,
    ADD COLUMN children_count INT NOT NULL DEFAULT 0,
    ADD COLUMN currency CHAR(3) NOT NULL DEFAULT 'RUB',
    ADD COLUMN pace VARCHAR(20) NOT NULL DEFAULT 'MODERATE',
    ADD COLUMN transport_preference VARCHAR(20) NULL,
    ADD COLUMN pace_settings TEXT NULL;

-- Синхронизация people_count с составом группы у существующих поездок
UPDATE trips SET adults_count = people_count, children_count = 0 WHERE people_count > 0;

ALTER TABLE trips
    ADD CONSTRAINT chk_trips_adults CHECK (adults_count >= 1),
    ADD CONSTRAINT chk_trips_children CHECK (children_count >= 0),
    ADD CONSTRAINT chk_trips_pace CHECK (pace IN ('SLOW', 'MODERATE', 'INTENSE', 'INDIVIDUAL'));
