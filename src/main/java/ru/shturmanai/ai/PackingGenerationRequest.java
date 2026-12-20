package ru.shturmanai.ai;

import ru.shturmanai.integration.weather.WeatherForecast;

import java.time.LocalDate;
import java.util.List;

/**
 * Данные поездки для генерации чек-листа вещей.
 */
public record PackingGenerationRequest(
        Long tripId,
        String city,
        LocalDate startDate,
        LocalDate endDate,
        int peopleCount,
        boolean withChildren,
        List<String> interests,
        WeatherForecast weather
) {}
