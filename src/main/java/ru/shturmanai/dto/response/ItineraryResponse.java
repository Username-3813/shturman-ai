package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Маршрут поездки")
public record ItineraryResponse(
        Long tripId,
        @Schema(description = "Статус поездки", example = "READY") String tripStatus,
        @Schema(description = "Дни маршрута с точками") List<DayResponse> days,
        @Schema(description = "Предупреждения последней успешной генерации") List<String> warnings
) {
}