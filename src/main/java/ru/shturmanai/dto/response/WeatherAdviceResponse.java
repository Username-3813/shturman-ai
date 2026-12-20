package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

@Schema(description = "Совет нейросети по погоде для поездки")
public record WeatherAdviceResponse(
        Long tripId,
        @Schema(description = "Советы по дням") List<DayAdviceResponse> days,
        @Schema(description = "Общий совет по поездке") String general,
        @Schema(description = "Когда совет был сгенерирован") Instant generatedAt
) {

    @Schema(description = "Совет по одному дню")
    public record DayAdviceResponse(
            @Schema(description = "Дата дня", example = "2026-07-12") String date,
            @Schema(description = "Вердикт: OK — погода не мешает, WATCH — стоит скорректировать план, BAD — выходить не стоит") String verdict,
            @Schema(description = "Текст совета") String advice
    ) {}

    public static WeatherAdviceResponse of(Long tripId, List<DayAdviceResponse> days, String general, java.time.LocalDateTime generatedAt) {
        return new WeatherAdviceResponse(tripId, days, general, generatedAt.toInstant(ZoneOffset.UTC));
    }
}
