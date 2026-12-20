-- V11: Пороги бюджета и фактические расходы (ТЗ 5.0, раздел 0.5, ГТ-056).
-- Состояние бюджета: GREEN до 90% включительно, YELLOW до 100%, ORANGE до 110%
-- (требуется подтверждение владельца), RED свыше 110%.
ALTER TABLE trips
    ADD COLUMN budget_state VARCHAR(20) NULL,
    ADD COLUMN budget_confirmed_at TIMESTAMP NULL,
    ADD CONSTRAINT chk_trips_budget_state CHECK (
        budget_state IS NULL OR budget_state IN ('GREEN', 'YELLOW', 'ORANGE', 'RED'));

-- Источник стоимости точек (ТЗ 8.2, ФТ-048, КА-025):
-- PROVIDER, REFERENCE, ESTIMATE, MANUAL
ALTER TABLE route_points
    ADD COLUMN cost_source VARCHAR(20) NULL,
    ADD COLUMN currency CHAR(3) NULL;
UPDATE route_points SET cost_source = 'ESTIMATE', currency = 'RUB';
ALTER TABLE route_points
    ALTER COLUMN cost_source SET NOT NULL,
    ALTER COLUMN currency SET NOT NULL,
    ADD CONSTRAINT chk_route_points_cost_source CHECK (
        cost_source IN ('PROVIDER', 'REFERENCE', 'ESTIMATE', 'MANUAL'));

ALTER TABLE route_points
    ADD COLUMN transport_cost_source VARCHAR(20) NULL,
    ADD CONSTRAINT chk_route_points_transport_cost_source CHECK (
        transport_cost_source IS NULL OR transport_cost_source IN ('PROVIDER', 'REFERENCE', 'ESTIMATE', 'MANUAL'));
UPDATE route_points SET transport_cost_source = 'ESTIMATE' WHERE transport_cost IS NOT NULL;

-- Фактические расходы: вводит владелец вручную (сумма, категория, день).
-- Остаток = бюджет - факт; прогноз = факт + неоплаченные плановые статьи.
CREATE TABLE expenses (
    id BIGSERIAL PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    day_plan_id BIGINT NULL,
    category VARCHAR(20) NOT NULL,
    amount NUMERIC(12,2) NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'RUB',
    note VARCHAR(500) NULL,
    source VARCHAR(20) NOT NULL DEFAULT 'MANUAL',
    created_by BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_expenses_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_expenses_day FOREIGN KEY (day_plan_id) REFERENCES day_plans (id) ON DELETE SET NULL,
    CONSTRAINT fk_expenses_user FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT chk_expenses_category CHECK (
        category IN ('FOOD', 'TICKETS', 'TRANSPORT', 'OTHER')),
    CONSTRAINT chk_expenses_source CHECK (source IN ('MANUAL', 'CHAT')),
    CONSTRAINT chk_expenses_amount CHECK (amount > 0)
);
CREATE INDEX idx_expenses_trip ON expenses (trip_id);
