package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Schema(description = "Создание ссылки для гостя. Тело необязательно")
public record CreateShareLinkRequest(

        @Schema(description = "Срок действия в днях, от 1 до 365. Пусто означает бессрочно", example = "7")
        @Min(value = 1, message = "должен быть не меньше 1")
        @Max(value = 365, message = "должен быть не больше 365")
        Integer expiresInDays
) {
}