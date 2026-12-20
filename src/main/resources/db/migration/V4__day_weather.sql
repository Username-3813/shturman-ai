-- V4: Таблица для хранения прогноза погоды по дням поездки.
CREATE TABLE day_weather (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    `date` DATE NOT NULL,
    temperature_min DECIMAL(5,1) NULL,
    temperature_max DECIMAL(5,1) NULL,
    precipitation_mm DECIMAL(6,1) NULL,
    precipitation_prob INT NULL,
    wind_speed_max DECIMAL(5,1) NULL,
    weather_code INT NULL,
    description VARCHAR(100) NULL,
    source VARCHAR(20) NOT NULL,
    captured_at DATETIME NOT NULL,
    CONSTRAINT fk_day_weather_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT uk_day_weather_trip_date UNIQUE (trip_id, `date`)
);
CREATE INDEX idx_day_weather_trip ON day_weather (trip_id);
