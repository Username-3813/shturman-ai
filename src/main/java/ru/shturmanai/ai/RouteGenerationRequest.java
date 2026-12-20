package ru.shturmanai.ai;

import ru.shturmanai.integration.weather.WeatherForecast;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record RouteGenerationRequest(
        Long tripId,
        String city,
        BigDecimal latitude,
        BigDecimal longitude,
        String timezone,
        LocalDate startDate,
        LocalDate endDate,
        BigDecimal budget,
        int peopleCount,
        int adultsCount,
        int childrenCount,
        String currency,
        List<String> interests,
        RoutePreferences preferences,
        boolean regenerate,
        WeatherForecast weather
) {}
