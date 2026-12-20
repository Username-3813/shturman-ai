package ru.shturmanai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "day_weather",
        uniqueConstraints = @UniqueConstraint(name = "uk_day_weather_trip_date", columnNames = {"trip_id", "date"}))
public class DayWeather {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false, updatable = false)
    private Long tripId;

    @Column(name = "`date`", nullable = false, updatable = false)
    private LocalDate date;

    @Column(name = "temperature_min", precision = 5, scale = 1)
    private BigDecimal temperatureMin;

    @Column(name = "temperature_max", precision = 5, scale = 1)
    private BigDecimal temperatureMax;

    @Column(name = "precipitation_mm", precision = 6, scale = 1)
    private BigDecimal precipitationMm;

    @Column(name = "precipitation_prob")
    private Integer precipitationProb;

    @Column(name = "wind_speed_max", precision = 5, scale = 1)
    private BigDecimal windSpeedMax;

    @Column(name = "weather_code")
    private Integer weatherCode;

    @Column(length = 100)
    private String description;

    @Column(name = "source", nullable = false, length = 20)
    private String source;

    @Column(name = "captured_at", nullable = false, updatable = false)
    private LocalDateTime capturedAt;

    @PrePersist
    void onCreate() {
        if (this.capturedAt == null) this.capturedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTripId() { return tripId; }
    public void setTripId(Long tripId) { this.tripId = tripId; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public BigDecimal getTemperatureMin() { return temperatureMin; }
    public void setTemperatureMin(BigDecimal v) { this.temperatureMin = v; }
    public BigDecimal getTemperatureMax() { return temperatureMax; }
    public void setTemperatureMax(BigDecimal v) { this.temperatureMax = v; }
    public BigDecimal getPrecipitationMm() { return precipitationMm; }
    public void setPrecipitationMm(BigDecimal v) { this.precipitationMm = v; }
    public Integer getPrecipitationProb() { return precipitationProb; }
    public void setPrecipitationProb(Integer v) { this.precipitationProb = v; }
    public BigDecimal getWindSpeedMax() { return windSpeedMax; }
    public void setWindSpeedMax(BigDecimal v) { this.windSpeedMax = v; }
    public Integer getWeatherCode() { return weatherCode; }
    public void setWeatherCode(Integer v) { this.weatherCode = v; }
    public String getDescription() { return description; }
    public void setDescription(String v) { this.description = v; }
    public String getSource() { return source; }
    public void setSource(String v) { this.source = v; }
    public LocalDateTime getCapturedAt() { return capturedAt; }
    public void setCapturedAt(LocalDateTime v) { this.capturedAt = v; }
}
