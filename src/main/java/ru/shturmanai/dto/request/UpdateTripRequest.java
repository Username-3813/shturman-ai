package ru.shturmanai.dto.request;

import ru.shturmanai.entity.TripStatus;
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

@Schema(description = "Изменение поездки. Передай только те поля, которые нужно изменить, и обязательно version")
public record UpdateTripRequest(

        @Schema(description = "Новое название", example = "Новое название")
        @Size(max = 255, message = "не должно быть длиннее 255 символов")
        String title,

        @Schema(description = "Новый город. Проверяется геокодером", example = "Сочи")
        @Size(max = 255, message = "не должен быть длиннее 255 символов")
        String city,

        @Schema(description = "Новая дата начала", example = "2026-10-11")
        LocalDate startDate,

        @Schema(description = "Новая дата окончания", example = "2026-10-13")
        LocalDate endDate,

        @Schema(description = "Новый бюджет, рубли", example = "30000")
        @DecimalMin(value = "0.0", message = "не может быть отрицательным")
        @Digits(integer = 10, fraction = 2, message = "допускается до 10 цифр и 2 знаков после запятой")
        BigDecimal budget,

        @Schema(description = "Новое количество человек, от 1 до 20", example = "3")
        @Min(value = 1, message = "должно быть не меньше 1")
        @Max(value = 20, message = "должно быть не больше 20")
        Integer peopleCount,

        @Schema(description = "Новое количество взрослых, от 1 (ТЗ 0.3)", example = "2")
        @Min(value = 1, message = "должно быть не меньше 1")
        @Max(value = 20, message = "должно быть не больше 20")
        Integer adultsCount,

        @Schema(description = "Новое количество детей, от 0 (ТЗ 0.3)", example = "1")
        @Min(value = 0, message = "должно быть не меньше 0")
        @Max(value = 20, message = "должно быть не больше 20")
        Integer childrenCount,

        @Schema(description = "Новый код валюты, MVP — RUB (ФТ-007)", example = "RUB")
        @Size(min = 3, max = 3, message = "трёхбуквенный код валюты")
        String currency,

        @Schema(description = "Новый темп: SLOW, MODERATE, INTENSE, INDIVIDUAL (ТЗ 0.4)", example = "SLOW")
        ru.shturmanai.ai.Pace pace,

        @Schema(description = "Предпочтительный транспорт: WALK, PUBLIC_TRANSPORT, TAXI, CARSHARING, COMBINED", example = "WALK")
        @jakarta.validation.constraints.Pattern(regexp = "WALK|PUBLIC_TRANSPORT|TAXI|CARSHARING|COMBINED",
                message = "допустимы WALK, PUBLIC_TRANSPORT, TAXI, CARSHARING, COMBINED")
        String transportPreference,

        @Schema(description = "Настройки индивидуального темпа (0.4): maxPointsPerDay 1–14, bufferMinutes 0–60, maxTransferMinutes 5–120")
        String paceSettings,

        @Schema(description = "Новый список интересов. Пустой список очищает интересы", example = "[\"музеи\"]")
        @Size(max = 20, message = "не больше 20 интересов")
        List<@NotBlank(message = "интерес не должен быть пустым")
                @Size(max = 50, message = "интерес не длиннее 50 символов") String> interests,

        @Schema(description = "Новый статус: ACTIVE, COMPLETED, CANCELED или ARCHIVED", example = "CANCELED")
        TripStatus status,

        @Schema(description = "Текущая версия поездки из последнего ответа сервера", example = "0")
        @NotNull(message = "обязательна")
        Long version
) {
}