package ru.shturmanai.ai;

import java.math.BigDecimal;
import java.util.List;

public record AiRouteResponse(List<Day> days, List<String> warnings) {

    public record Day(String date, String title, String summary, List<Point> points) {
    }

    public record Point(
            String name,
            String type,
            String address,
            Double latitude,
            Double longitude,
            String startTime,
            String endTime,
            Integer durationMinutes,
            BigDecimal costEstimate,
            String description,
            Double confidence,
            Transport transportFromPrevious,
            String dgisId
    ) {
    }

    /**
     * Переезд от предыдущей точки дня к этой. Для первой точки дня не задаётся.
     */
    public record Transport(String mode, Integer minutes, BigDecimal cost, String note) {
    }
}
