package ru.shturmanai.dto.response;

import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.RoutePoint;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

@Schema(description = "День маршрута")
public record DayResponse(
        Long id,
        Long tripId,
        @Schema(description = "Номер дня в поездке, начиная с 1") int dayNumber,
        LocalDate date,
        String title,
        String summary,
        @Schema(description = "Точки дня в порядке посещения") List<PointResponse> points,
        @Schema(description = "Прогноз погоды (сохранённый снимок при генерации)") WeatherResponse weather,
        Instant createdAt,
        Instant updatedAt,
        @Schema(description = "Версия для оптимистичной блокировки") Long version
) {
    public static DayResponse from(DayPlan day, List<RoutePoint> points) {
        return new DayResponse(day.getId(), day.getTripId(), day.getDayNumber(), day.getDate(),
                day.getTitle(), day.getSummary(),
                points.stream().map(PointResponse::from).toList(), null,
                day.getCreatedAt().toInstant(ZoneOffset.UTC),
                day.getUpdatedAt().toInstant(ZoneOffset.UTC),
                day.getVersion());
    }

    public static DayResponse from(DayPlan day, List<RoutePoint> points, DayWeather weather) {
        return new DayResponse(day.getId(), day.getTripId(), day.getDayNumber(), day.getDate(),
                day.getTitle(), day.getSummary(),
                points.stream().map(PointResponse::from).toList(),
                weather == null ? null : WeatherResponse.from(weather),
                day.getCreatedAt().toInstant(ZoneOffset.UTC),
                day.getUpdatedAt().toInstant(ZoneOffset.UTC),
                day.getVersion());
    }

    @Schema(description = "Прогноз погоды на день")
    public record WeatherResponse(
            LocalDate date,
            BigDecimal temperatureMin,
            BigDecimal temperatureMax,
            BigDecimal precipitationMm,
            Integer precipitationProb,
            BigDecimal windSpeedMax,
            Integer weatherCode,
            String description,
            String source
    ) {
        public static WeatherResponse from(DayWeather e) {
            return new WeatherResponse(e.getDate(), e.getTemperatureMin(), e.getTemperatureMax(),
                    e.getPrecipitationMm(), e.getPrecipitationProb(), e.getWindSpeedMax(),
                    e.getWeatherCode(), e.getDescription(), e.getSource());
        }
    }
}
