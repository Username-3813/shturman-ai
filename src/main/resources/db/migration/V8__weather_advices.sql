-- V8: Кешированный совет нейросети по погоде (последний ответ на поездку).
CREATE TABLE weather_advices (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trip_id BIGINT NOT NULL,
    payload TEXT NOT NULL,
    generated_at DATETIME NOT NULL,
    CONSTRAINT fk_weather_advices_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT uk_weather_advices_trip UNIQUE (trip_id)
);
