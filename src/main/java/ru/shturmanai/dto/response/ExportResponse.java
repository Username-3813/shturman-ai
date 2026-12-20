package ru.shturmanai.dto.response;

import ru.shturmanai.entity.ExportFile;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.ZoneOffset;

@Schema(description = "Состояние экспорта")
public record ExportResponse(
        Long exportId,
        Long tripId,
        @Schema(example = "PDF") String type,
        @Schema(description = "PENDING, READY или FAILED") String status,
        Instant createdAt
) {
    public static ExportResponse from(ExportFile file) {
        return new ExportResponse(
                file.getId(),
                file.getTripId(),
                file.getType(),
                file.getStatus().name(),
                file.getCreatedAt().toInstant(ZoneOffset.UTC));
    }
}