package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Созданная задача генерации")
public record GenerateJobResponse(
        @Schema(description = "Номер задачи для опроса статуса") Long jobId,
        @Schema(description = "Статус задачи", example = "PENDING") String status,
        Long tripId
) {
}