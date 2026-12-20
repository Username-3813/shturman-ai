CREATE TABLE users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'USER',
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT uk_users_email UNIQUE (email)
);

CREATE TABLE refresh_tokens (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at DATETIME NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id);

CREATE TABLE trips (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    city VARCHAR(255) NOT NULL,
    city_latitude DECIMAL(9,6) NOT NULL,
    city_longitude DECIMAL(9,6) NOT NULL,
    city_timezone VARCHAR(64) NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    budget DECIMAL(12,2) NOT NULL,
    people_count INT NOT NULL DEFAULT 1,
    interests TEXT,
    preferences TEXT,
    status VARCHAR(20) NOT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_trips_owner FOREIGN KEY (owner_id) REFERENCES users (id)
);
CREATE INDEX idx_trips_owner ON trips (owner_id);
CREATE INDEX idx_trips_owner_status ON trips (owner_id, status);

CREATE TABLE day_plans (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    day_number INT NOT NULL,
    `date` DATE NOT NULL,
    title VARCHAR(255),
    summary TEXT,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_day_plans_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT uk_day_plans_trip_day UNIQUE (trip_id, day_number)
);

CREATE TABLE route_points (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    day_plan_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    address VARCHAR(500),
    latitude DECIMAL(9,6),
    longitude DECIMAL(9,6),
    start_time TIME,
    end_time TIME,
    duration_minutes INT,
    cost_estimate DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    order_index INT NOT NULL,
    source VARCHAR(20) NOT NULL,
    confidence DECIMAL(3,2),
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_route_points_day FOREIGN KEY (day_plan_id) REFERENCES day_plans (id) ON DELETE CASCADE
);
CREATE INDEX idx_route_points_day_order ON route_points (day_plan_id, order_index);

CREATE TABLE offers (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL DEFAULT 'TRANSPORT',
    external_id VARCHAR(255) NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    price DECIMAL(12,2) NOT NULL,
    provider VARCHAR(50) NOT NULL,
    url VARCHAR(1000),
    status VARCHAR(20) NOT NULL,
    previous_price DECIMAL(12,2),
    last_checked_at DATETIME,
    metadata TEXT,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT fk_offers_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT uk_offers_trip_provider_external UNIQUE (trip_id, provider, external_id)
);

CREATE TABLE budget_snapshots (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    total_budget DECIMAL(12,2) NOT NULL,
    planned_expenses DECIMAL(12,2) NOT NULL,
    remaining DECIMAL(12,2) NOT NULL,
    calculated_at DATETIME NOT NULL,
    details TEXT,
    CONSTRAINT fk_budget_snapshots_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE
);

CREATE TABLE chat_messages (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    day_plan_id BIGINT,
    user_id BIGINT,
    sender_type VARCHAR(20) NOT NULL,
    content TEXT NOT NULL,
    metadata TEXT,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_chat_messages_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_chat_messages_day FOREIGN KEY (day_plan_id) REFERENCES day_plans (id) ON DELETE SET NULL,
    CONSTRAINT fk_chat_messages_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL
);
CREATE INDEX idx_chat_messages_trip_created ON chat_messages (trip_id, created_at);

CREATE TABLE ai_generation_jobs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    request_payload TEXT,
    response_payload TEXT,
    error_message TEXT,
    started_at DATETIME,
    finished_at DATETIME,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_ai_jobs_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE
);
CREATE INDEX idx_ai_jobs_trip_status ON ai_generation_jobs (trip_id, status);

CREATE TABLE shared_links (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    token VARCHAR(64) NOT NULL,
    permission VARCHAR(20) NOT NULL DEFAULT 'VIEW',
    expires_at DATETIME,
    created_by BIGINT NOT NULL,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_shared_links_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_shared_links_user FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT uk_shared_links_token UNIQUE (token)
);

CREATE TABLE export_files (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL DEFAULT 'PDF',
    file_path VARCHAR(500),
    status VARCHAR(20) NOT NULL,
    created_by BIGINT NOT NULL,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_export_files_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_export_files_user FOREIGN KEY (created_by) REFERENCES users (id)
);