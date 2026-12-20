package ru.shturmanai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Последний совет нейросети по погоде для поездки (кеш ответа).
 */
@Entity
@Table(name = "weather_advices",
        uniqueConstraints = @UniqueConstraint(name = "uk_weather_advices_trip", columnNames = "trip_id"))
public class WeatherAdvice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false, updatable = false)
    private Long tripId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "generated_at", nullable = false)
    private LocalDateTime generatedAt;

    public WeatherAdvice() {}

    public WeatherAdvice(Long tripId, String payload) {
        this.tripId = tripId;
        this.payload = payload;
        this.generatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTripId() { return tripId; }
    public void setTripId(Long tripId) { this.tripId = tripId; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public LocalDateTime getGeneratedAt() { return generatedAt; }
    public void setGeneratedAt(LocalDateTime generatedAt) { this.generatedAt = generatedAt; }
}
