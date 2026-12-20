package ru.shturmanai.ai;

import java.util.List;

/**
 * Контекст для генерации совета по погоде: прогноз на каждый день
 * и уже запланированные точки маршрута.
 */
public record WeatherAdviceRequest(
        Long tripId,
        String city,
        List<DayContext> days
) {

    public record DayContext(String date, String weatherSummary, List<String> points) {}
}
