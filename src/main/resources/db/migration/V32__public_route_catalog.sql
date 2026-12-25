-- Публикуется отдельный снимок, а не приватная поездка. Одна заявка/публикация на поездку.
CREATE TABLE route_publications (
    id UUID PRIMARY KEY,
    source_trip_id BIGINT NOT NULL UNIQUE REFERENCES trips(id) ON DELETE CASCADE,
    source_route_version BIGINT NOT NULL CHECK (source_route_version>=0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING','PUBLISHED','REJECTED')),
    title VARCHAR(120) NOT NULL CHECK (btrim(title)<>''),
    description VARCHAR(1000) NOT NULL CHECK (btrim(description)<>''),
    city VARCHAR(255) NOT NULL,
    city_key TEXT NOT NULL,
    search_text TEXT NOT NULL,
    duration_days INT NOT NULL CHECK (duration_days BETWEEN 1 AND 14),
    attraction_count INT NOT NULL CHECK (attraction_count>0),
    estimated_per_person NUMERIC(14,2) CHECK (estimated_per_person>=0),
    budget_completeness INT CHECK (budget_completeness BETWEEN 0 AND 100),
    pace VARCHAR(20) NOT NULL CHECK (pace IN ('SLOW','MODERATE','INTENSE','INDIVIDUAL')),
    season VARCHAR(8) NOT NULL CHECK (season IN ('WINTER','SPRING','SUMMER','AUTUMN')),
    group_kind VARCHAR(8) NOT NULL CHECK (group_kind IN ('SOLO','COUPLE','FAMILY','GROUP')),
    family_suitable BOOLEAN,
    categories TEXT[] NOT NULL CHECK (cardinality(categories)<=8),
    itinerary TEXT NOT NULL CHECK (char_length(itinerary) BETWEEN 2 AND 160000),
    submitted_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ,
    decided_at TIMESTAMPTZ,
    moderation_reason VARCHAR(24),
    CHECK (
        (status='PENDING' AND published_at IS NULL AND decided_at IS NULL AND moderation_reason IS NULL)
        OR (status='PUBLISHED' AND published_at IS NOT NULL AND decided_at IS NOT NULL AND moderation_reason IS NULL)
        OR (status='REJECTED' AND decided_at IS NOT NULL AND moderation_reason IN
            ('PERSONAL_DATA','INACCURATE','INAPPROPRIATE','RIGHTS','OTHER') AND moderation_reason IS NOT NULL)
    )
);
CREATE INDEX idx_route_publications_latest ON route_publications(published_at DESC,id) WHERE status='PUBLISHED';
CREATE INDEX idx_route_publications_filter ON route_publications(city_key,duration_days) WHERE status='PUBLISHED';
CREATE INDEX idx_route_publications_pending ON route_publications(submitted_at,id) WHERE status='PENDING';

CREATE TABLE route_publication_favorites (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    publication_id UUID NOT NULL REFERENCES route_publications(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id,publication_id)
);
CREATE INDEX idx_route_publication_favorites_count ON route_publication_favorites(publication_id);

CREATE TABLE route_publication_ratings (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    publication_id UUID NOT NULL REFERENCES route_publications(id) ON DELETE CASCADE,
    score SMALLINT NOT NULL CHECK (score BETWEEN 1 AND 5),
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id,publication_id)
);
CREATE INDEX idx_route_publication_ratings_count ON route_publication_ratings(publication_id);
