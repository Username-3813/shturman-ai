package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Добавление места из поиска 2ГИС в день маршрута")
public record AddPlaceRequest(
        @Schema(description = "Название места", example = "Казанский кремль")
        @NotBlank(message = "Название места не должно быть пустым")
        @Size(max = 255, message = "Название не длиннее 255 символов")
        String name,

        @Schema(description = "Адрес места", example = "ул. Кремлёвская, 1")
        @Size(max = 500, message = "Адрес не длиннее 500 символов")
        String address,

        @Schema(description = "Широта", example = "55.796289")
        @NotNull(message = "Широта обязательна")
        @DecimalMin(value = "-90", message = "Широта от -90 до 90")
        @DecimalMax(value = "90", message = "Широта от -90 до 90")
        BigDecimal latitude,

        @Schema(description = "Долгота", example = "49.108795")
        @NotNull(message = "Долгота обязательна")
        @DecimalMin(value = "-180", message = "Долгота от -180 до 180")
        @DecimalMax(value = "180", message = "Долгота от -180 до 180")
        BigDecimal longitude,

        @Schema(description = "ID объекта 2ГИС. Без ID добавляется неподтверждённая ручная точка")
        @Size(max = 128, message = "Идентификатор не длиннее 128 символов")
        String externalId,

        @Schema(description = "Рубрики 2ГИС для подбора типа точки", example = "[\"Музеи\"]")
        List<String> rubrics
) {
}
