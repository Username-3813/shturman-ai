package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Schema(description = "Создание поездки")
public record CreateTripRequest(

        @Schema(description = "Название поездки", example = "Казань на выходные")
        @NotBlank(message = "не должно быть пустым")
        @Size(max = 255, message = "не должно быть длиннее 255 символов")
        String title,

        @Schema(description = "Город назначения", example = "Казань")
        @NotBlank(message = "не должен быть пустым")
        @Size(max = 255, message = "не должен быть длиннее 255 символов")
        String city,

        @Schema(description = "Дата начала", example = "2026-10-10")
        @NotNull(message = "обязательна")
        LocalDate startDate,

        @Schema(description = "Дата окончания, не раньше даты начала", example = "2026-10-12")
        @NotNull(message = "обязательна")
        LocalDate endDate,

        @Schema(description = "Бюджет на всю группу, рубли", example = "25000")
        @NotNull(message = "обязателен")
        @DecimalMin(value = "0.0", message = "не может быть отрицательным")
        @Digits(integer = 10, fraction = 2, message = "допускается до 10 цифр и 2 знаков после запятой")
        BigDecimal budget,

        @Schema(description = "Количество человек, от 1 до 20", example = "2")
        @NotNull(message = "обязательно")
        @Min(value = 1, message = "должно быть не меньше 1")
        @Max(value = 20, message = "должно быть не больше 20")
        Integer peopleCount,

        @Schema(description = "Интересы. Необязательное поле", example = "[\"история\", \"еда\", \"прогулки\"]")
        @Size(max = 20, message = "не больше 20 интересов")
        List<@NotBlank(message = "интерес не должен быть пустым")
                @Size(max = 50, message = "интерес не длиннее 50 символов") String> interests
) {
}