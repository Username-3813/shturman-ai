package ru.shturmanai.dto.response;

import ru.shturmanai.entity.AiGenerationJob;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Schema(description = "Состояние задачи генерации")
public record JobResponse(
        Long jobId,
        Long tripId,
        @Schema(description = "PENDING, RUNNING, SUCCEEDED, PARTIAL, FAILED или DEAD") String status,
        @Schema(description = "Проблемы или причина неудачи") String errorMessage,
        @Schema(description = "Предупреждения о маршруте") List<String> warnings,
        @Schema(description = "Тип задачи: FULL или PARTIAL") String jobType,
        @Schema(description = "Режим подбора: AI или SERVER_RULES") String selectionMode,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Long plannerProfileVersion,
        int attemptCount,
        Instant nextAttemptAt
) {
    public static JobResponse from(AiGenerationJob job, List<String> warnings) {
        return new JobResponse(
                job.getId(),
                job.getTripId(),
                job.getStatus().name(),
                job.getErrorMessage(),
                warnings,
                job.getJobType() == null ? "FULL" : job.getJobType().name(),
                job.getSelectionMode() == null ? null : job.getSelectionMode().name(),
                toInstant(job.getCreatedAt()),
                toInstant(job.getStartedAt()),
                toInstant(job.getFinishedAt()), job.getPlannerProfileVersion(),job.getAttemptCount(),toInstant(job.getNextAttemptAt()));
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}