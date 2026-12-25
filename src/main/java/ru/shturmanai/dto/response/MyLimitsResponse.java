package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Раздел «Мои лимиты» (ТЗ 0.9)")
public record MyLimitsResponse(
        @Schema(description = "Местное время сброса суточных квот") String resetAtLocal,
        @Schema(description = "Момент сброса, UTC") String resetAtUtc,
        @Schema(description = "Действует ли резерв путешественника сейчас (даты активной поездки)") boolean travelReserveActive,
        @Schema(description = "Состояния квот") List<QuotaStateResponse> quotas,
        ru.shturmanai.service.quota.QuotaService.GenerationState fullGeneration
) {

    public record QuotaStateResponse(
            String type,
            String label,
            int usedDay,
            int limitDay,
            int remainingDay,
            Integer usedMonth,
            Integer limitMonth,
            Integer remainingMonth,
            int reserveRemaining,
            String resetAtUtc,
            @Schema(description = "Подпись вида «Осталась 1 из 2 за сутки»") String summary,
            List<String> warnings
    ) {
    }
}
