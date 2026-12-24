-- Один актуальный расчёт на поездку. Подтверждение и изменения маршрута атомарны.
CREATE TABLE budget_optimization_previews (
    trip_id BIGINT PRIMARY KEY REFERENCES trips(id) ON DELETE CASCADE,
    preview_id UUID NOT NULL UNIQUE,
    route_version BIGINT NOT NULL,
    budget_revision VARCHAR(64) NOT NULL,
    state VARCHAR(16) NOT NULL CHECK(state IN ('READY','APPLIED','REJECTED')),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    payload TEXT NOT NULL,
    handled_at TIMESTAMPTZ,
    applied_route_version BIGINT,
    CHECK(expires_at > created_at),
    CHECK((state='READY') = (handled_at IS NULL)),
    CHECK((state='APPLIED') = (applied_route_version IS NOT NULL)),
    CHECK(applied_route_version IS NULL OR applied_route_version > route_version)
);
