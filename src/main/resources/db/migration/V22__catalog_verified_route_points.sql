-- Старым точкам не присваиваем фиктивные идентификаторы или время проверки.
ALTER TABLE route_points
    ADD COLUMN dgis_id VARCHAR(128),
    ADD COLUMN catalog_verified_at TIMESTAMP,
    ADD CONSTRAINT chk_route_points_catalog_provenance CHECK (
        (dgis_id IS NULL AND catalog_verified_at IS NULL)
        OR (dgis_id IS NOT NULL AND btrim(dgis_id) <> ''
            AND catalog_verified_at IS NOT NULL AND latitude IS NOT NULL AND longitude IS NOT NULL)
    );
