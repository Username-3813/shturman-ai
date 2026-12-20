package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Создание или изменение пункта чек-листа вещей")
public record SavePackingItemRequest(
        @Schema(description = "Название вещи", example = "Зонт")
        @NotBlank(message = "Название вещи не должно быть пустым")
        @Size(max = 255, message = "Название не длиннее 255 символов")
        String name,

        @Schema(description = "Категория: CLOTHES, HYGIENE, TECH, DOCUMENTS, MEDICINE, FOOD, OTHER", example = "OTHER")
        @Pattern(regexp = "CLOTHES|HYGIENE|TECH|DOCUMENTS|MEDICINE|FOOD|OTHER",
                message = "Категория должна быть одной из: CLOTHES, HYGIENE, TECH, DOCUMENTS, MEDICINE, FOOD, OTHER")
        String category,

        @Schema(description = "Количество на группу", example = "2")
        @Min(value = 1, message = "Количество от 1")
        @Max(value = 100, message = "Количество не больше 100")
        Integer quantity,

        @Schema(description = "Отметка «взял»")
        Boolean packed
) {}
