package ru.shturmanai.dto.request;

import ru.shturmanai.ai.Pace;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Schema(description = "Запрос генерации маршрута. Тело необязательно")
public record GenerateItineraryRequest(

        @Schema(description = "Заменить существующий маршрут. По умолчанию false", example = "false")
        Boolean regenerate,

        @Schema(description = "Ожидаемая версия маршрута. Обязательна при regenerate=true для подтверждения актуальной версии (ТЗ 0.6, ГТ-039)", example = "4")
        Long expectedRouteVersion,

        @Valid
        PreferencesRequest preferences,
        @Valid @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) PlanningRequest planning,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean useTravelerProfile,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        ru.shturmanai.ai.DailyPlanningSettings dailyPlanning
) {

    public GenerateItineraryRequest(Boolean regenerate, Long expectedRouteVersion, PreferencesRequest preferences,
                                    PlanningRequest planning, Boolean useTravelerProfile) {
        this(regenerate,expectedRouteVersion,preferences,planning,useTravelerProfile,null);
    }

    public GenerateItineraryRequest(Boolean regenerate, Long expectedRouteVersion, PreferencesRequest preferences) {
        this(regenerate, expectedRouteVersion, preferences, null, null);
    }

    public GenerateItineraryRequest(Boolean regenerate, Long expectedRouteVersion, PreferencesRequest preferences, PlanningRequest planning) {
        this(regenerate, expectedRouteVersion, preferences, planning, null);
    }

    /** Если planning передано, null часов снимает ограничение в старом режиме; при настроенной логистике сохраняет часы поездки. */
    public record PlanningRequest(java.time.LocalTime arrivalTime, java.time.LocalTime departureTime,
            @jakarta.validation.constraints.Size(max = 72)
            java.util.List<@jakarta.validation.constraints.NotBlank
                @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9_:@.-]{1,128}") String> requiredPlaceIds,
            Boolean allowRevisit) {}

    @Schema(description = "Пожелания к маршруту")
    public record PreferencesRequest(

            @Schema(description = "Темп: SLOW, MODERATE, INTENSE, INDIVIDUAL. По умолчанию берётся из поездки", example = "SLOW")
            Pace pace,

            @Schema(description = "Поездка с детьми. По умолчанию false", example = "false")
            Boolean withChildren,

            @Schema(description = "Максимум пешком за день, км, от 1 до 50. По умолчанию 10", example = "10")
            @Min(value = 1, message = "должен быть не меньше 1")
            @Max(value = 50, message = "должен быть не больше 50")
            Integer maxDailyWalkingKm,

            @Schema(description = "Настройки индивидуального темпа (0.4): maxPointsPerDay 1–14, bufferMinutes 0–60, maxTransferMinutes 5–120")
            PaceSettings paceSettings
    ) {

        @Schema(description = "Настройки индивидуального темпа (ТЗ 0.4)")
        public record PaceSettings(
                @Min(value = 1, message = "должно быть не меньше 1")
                @Max(value = 14, message = "должно быть не больше 14")
                Integer maxPointsPerDay,
                @Min(value = 0, message = "должно быть не меньше 0")
                @Max(value = 60, message = "должно быть не больше 60")
                Integer bufferMinutes,
                @Min(value = 5, message = "должно быть не меньше 5")
                @Max(value = 120, message = "должно быть не больше 120")
                Integer maxTransferMinutes
        ) {
        }
    }
}
