package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Созданная задача генерации")
public record GenerateJobResponse(
        @Schema(description = "Номер задачи для опроса статуса") Long jobId,
        @Schema(description = "Статус задачи", example = "PENDING") String status,
        Long tripId,
        @Schema(description = "Тип задачи: FULL или PARTIAL (квоты 0.9)") String jobType,
        @Schema(description = "Режим подбора мест: AI или SERVER_RULES (ГТ-065)") String selectionMode,
        @Schema(description = "Предупреждения приёма задачи") java.util.List<String> warnings,
        Long plannerProfileVersion
) {
    public static GenerateJobResponse from(ru.shturmanai.entity.AiGenerationJob job, java.util.List<String> warnings) {
        return new GenerateJobResponse(
                job.getId(),
                job.getStatus().name(),
                job.getTripId(),
                job.getJobType() == null ? "FULL" : job.getJobType().name(),
                job.getSelectionMode() == null ? null : job.getSelectionMode().name(),
                warnings, job.getPlannerProfileVersion());
    }
}