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
        PreferencesRequest preferences
) {

    @Schema(description = "Пожелания к маршруту")
    public record PreferencesRequest(

            @Schema(description = "Темп: SLOW, MODERATE, INTENSE, INDIVIDUAL. По умолчанию берётся из поездки", example = "SLOW")
            Pace pace,

            @Schema(description = "Поездка с детьми. По умолчанию false", example = "false")
            Boolean withChildren,

            @Schema(description = "Максимум пешком за день, км, от 1 до 50. По умолчанию 10", example = "10")
            @Min(value = 1, message = "должен быть не меньше 1")
            @Max(value = 50, message = "должен быть не больше 50")
            Integer maxDailyWalkingKm
    ) {
    }
}
