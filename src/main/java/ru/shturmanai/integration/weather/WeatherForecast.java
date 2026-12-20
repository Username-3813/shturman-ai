package ru.shturmanai.integration.weather;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record WeatherForecast(
        String city,
        LocalDate startDate,
        LocalDate endDate,
        List<DayForecast> days
) {
    public record DayForecast(
            LocalDate date,
            BigDecimal temperatureMin,
            BigDecimal temperatureMax,
            BigDecimal precipitationMm,
            Integer precipitationProb,
            BigDecimal windSpeedMax,
            Integer weatherCode,
            String description
    ) {}
}
