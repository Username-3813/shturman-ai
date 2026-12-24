-- Исторические значения AI/ESTIMATE/PROVIDER/REFERENCE не имеют проверяемого
-- источника и даты. Сохраняем их отдельно, не выдаём за известные цены.
CREATE TABLE legacy_route_prices (
    point_id BIGINT PRIMARY KEY REFERENCES route_points(id) ON DELETE CASCADE,
    visit_amount NUMERIC(12,2),
    visit_source VARCHAR(20),
    transport_amount NUMERIC(12,2),
    transport_source VARCHAR(20)
);
INSERT INTO legacy_route_prices(point_id,visit_amount,visit_source,transport_amount,transport_source)
SELECT id,
    CASE WHEN cost_source<>'MANUAL' OR cost_estimate<0 THEN cost_estimate END,
    CASE WHEN cost_estimate IS NOT NULL AND (cost_source<>'MANUAL' OR cost_estimate<0) THEN cost_source END,
    CASE WHEN transport_cost_source IS DISTINCT FROM 'MANUAL' OR transport_cost<0 OR transport_mode IS NULL THEN transport_cost END,
    CASE WHEN transport_cost IS NOT NULL AND (transport_cost_source IS DISTINCT FROM 'MANUAL' OR transport_cost<0 OR transport_mode IS NULL)
        THEN transport_cost_source END
FROM route_points
WHERE (cost_estimate IS NOT NULL AND (cost_source<>'MANUAL' OR cost_estimate<0))
   OR (transport_cost IS NOT NULL AND (transport_cost_source IS DISTINCT FROM 'MANUAL' OR transport_cost<0 OR transport_mode IS NULL));
UPDATE route_points SET cost_estimate=NULL,cost_source='ESTIMATE'
WHERE cost_estimate IS NOT NULL AND (cost_source<>'MANUAL' OR cost_estimate<0);
UPDATE route_points SET transport_cost=NULL,transport_cost_source=NULL
WHERE transport_cost IS NOT NULL AND (transport_cost_source IS DISTINCT FROM 'MANUAL' OR transport_cost<0 OR transport_mode IS NULL);
UPDATE route_points SET transport_cost_source=NULL WHERE transport_cost IS NULL;
ALTER TABLE route_points
    ADD COLUMN visit_price_quality VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN visit_price_unit VARCHAR(16) NOT NULL DEFAULT 'PER_PERSON',
    ADD COLUMN visit_child_rate NUMERIC(12,2),
    ADD COLUMN visit_price_reference VARCHAR(500),
    ADD COLUMN visit_price_checked_on DATE,
    ADD COLUMN leg_price_quality VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN leg_price_unit VARCHAR(16) NOT NULL DEFAULT 'PER_PERSON',
    ADD COLUMN leg_child_rate NUMERIC(12,2),
    ADD COLUMN leg_price_reference VARCHAR(500),
    ADD COLUMN leg_price_checked_on DATE;
UPDATE route_points SET visit_price_quality='APPROXIMATE' WHERE cost_estimate IS NOT NULL;
UPDATE route_points SET leg_price_quality='APPROXIMATE',
    leg_price_unit=CASE WHEN transport_mode IN ('TAXI','CAR') THEN 'PER_GROUP' ELSE 'PER_PERSON' END
WHERE transport_cost IS NOT NULL;
ALTER TABLE route_points
    ADD CONSTRAINT chk_visit_price_v27 CHECK (
      visit_price_unit IN ('PER_PERSON','PER_GROUP')
      AND (visit_child_rate IS NULL OR (visit_child_rate>=0 AND visit_price_unit='PER_PERSON'))
      AND ((visit_price_quality='UNKNOWN' AND cost_estimate IS NULL AND visit_child_rate IS NULL
          AND visit_price_reference IS NULL AND visit_price_checked_on IS NULL)
        OR (visit_price_quality IN ('CONFIRMED','APPROXIMATE') AND cost_estimate IS NOT NULL AND cost_estimate>=0
          AND (visit_price_quality<>'CONFIRMED' OR (visit_price_reference IS NOT NULL
            AND length(btrim(visit_price_reference))>0 AND visit_price_checked_on IS NOT NULL))))),
    ADD CONSTRAINT chk_leg_price_v27 CHECK (
      leg_price_unit IN ('PER_PERSON','PER_GROUP')
      AND (leg_child_rate IS NULL OR (leg_child_rate>=0 AND leg_price_unit='PER_PERSON'))
      AND ((leg_price_quality='UNKNOWN' AND transport_cost IS NULL AND leg_child_rate IS NULL
          AND leg_price_reference IS NULL AND leg_price_checked_on IS NULL)
        OR (leg_price_quality IN ('CONFIRMED','APPROXIMATE') AND transport_mode IS NOT NULL
          AND transport_cost_source IS NOT NULL AND transport_cost IS NOT NULL AND transport_cost>=0
          AND (leg_price_quality<>'CONFIRMED' OR (leg_price_reference IS NOT NULL
            AND length(btrim(leg_price_reference))>0 AND leg_price_checked_on IS NOT NULL)))));
ALTER TABLE expenses DROP CONSTRAINT chk_expenses_category;
ALTER TABLE expenses ADD CONSTRAINT chk_expenses_category CHECK (category IN ('FOOD','TICKETS','TRANSPORT','ENTERTAINMENT','OTHER'));
ALTER TABLE expenses
    ADD COLUMN route_point_id BIGINT REFERENCES route_points(id) ON DELETE SET NULL,
    ADD COLUMN article_kind VARCHAR(16) CHECK (article_kind IN ('VISIT','TRANSPORT')),
    ADD COLUMN settles_article BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_expenses_link CHECK (route_point_id IS NULL OR article_kind IS NOT NULL);
CREATE INDEX idx_expenses_point ON expenses(route_point_id) WHERE route_point_id IS NOT NULL;
CREATE TABLE budget_category_limits (
    trip_id BIGINT NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
    category VARCHAR(20) NOT NULL CHECK (category IN ('FOOD','TICKETS','TRANSPORT','ENTERTAINMENT','OTHER')),
    amount NUMERIC(12,2) NOT NULL CHECK (amount>=0),
    PRIMARY KEY (trip_id,category)
);
ALTER TABLE trips ADD COLUMN budget_confirmed_signature VARCHAR(64);
UPDATE trips SET budget_confirmed_at=NULL WHERE budget_confirmed_at IS NOT NULL;
-- Снимок хранит точную сумму для всей группы, а не обрезанную до цены одной статьи.
ALTER TABLE budget_snapshots ALTER COLUMN planned_expenses TYPE NUMERIC(24,2),
    ALTER COLUMN remaining TYPE NUMERIC(24,2);
