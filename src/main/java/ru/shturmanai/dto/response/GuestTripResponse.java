package ru.shturmanai.dto.response;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

@Schema(description = "Маршрут поездки для гостя, открывшего ссылку")
public record GuestTripResponse(
        String title,
        String city,
        LocalDate startDate,
        LocalDate endDate,
        int peopleCount,
        List<String> interests,
        String status,
        List<GuestDay> days,
        GuestBudget budget
) {

    public record GuestDay(int dayNumber, LocalDate date, String title, String summary, List<GuestPoint> points) {
    }

    public record GuestPoint(
            String type,
            String name,
            String description,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            @Schema(type = "string", example = "10:00") @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            @Schema(type = "string", example = "12:00") @JsonFormat(pattern = "HH:mm") LocalTime endTime,
            Integer durationMinutes,
            @Schema(description = "Известная оценка для всей группы, рубли; null при неполной цене") BigDecimal costEstimate,
            int orderIndex
    ) {
    }

    public record GuestBudget(
            BigDecimal totalBudget,
            BigDecimal plannedExpenses,
            BigDecimal remaining,
            boolean overBudget,
            Map<String, BigDecimal> byCategory
    ) {
    }
}