package ru.shturmanai.integration.weather;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record WeatherForecast(
        String city,
        LocalDate startDate,
        LocalDate endDate,
        List<DayForecast> days,
        String timezone,
        List<HourForecast> hours
) {
    public WeatherForecast {
        days = days == null ? List.of() : List.copyOf(days);
        hours = hours == null ? List.of() : List.copyOf(hours);
    }
    public WeatherForecast(String city, LocalDate startDate, LocalDate endDate, List<DayForecast> days) {
        this(city,startDate,endDate,days,null,List.of());
    }

    /** Осадки относятся к предыдущему часу (до time), температура и ветер — к time. */
    public record HourForecast(java.time.LocalDateTime time, BigDecimal temperature,
                               BigDecimal precipitation, Integer precipitationProb,
                               BigDecimal windSpeed, Integer weatherCode) {}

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
