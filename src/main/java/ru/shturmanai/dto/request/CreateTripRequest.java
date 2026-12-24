package ru.shturmanai.dto.request;

import ru.shturmanai.ai.Pace;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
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

        @Schema(description = "Количество человек, от 1 до 20. Используется, если не заданы взрослые и дети", example = "2")
        @NotNull(message = "обязательно")
        @Min(value = 1, message = "должно быть не меньше 1")
        @Max(value = 20, message = "должно быть не больше 20")
        Integer peopleCount,

        @Schema(description = "Количество взрослых, от 1 (ТЗ 0.3, ГТ-054)", example = "2")
        @Min(value = 1, message = "должно быть не меньше 1")
        @Max(value = 20, message = "должно быть не больше 20")
        Integer adultsCount,

        @Schema(description = "Количество детей, от 0 (ТЗ 0.3, ФТ-098)", example = "1")
        @Min(value = 0, message = "должно быть не меньше 0")
        @Max(value = 20, message = "должно быть не больше 20")
        Integer childrenCount,

        @Schema(description = "Код валюты, MVP — RUB (ФТ-007)", example = "RUB")
        @Size(min = 3, max = 3, message = "трёхбуквенный код валюты")
        String currency,

        @Schema(description = "Темп: SLOW, MODERATE, INTENSE, INDIVIDUAL (ТЗ 0.4)", example = "MODERATE")
        Pace pace,

        @Schema(description = "Предпочтительный транспорт: WALK, PUBLIC_TRANSPORT, TAXI, CARSHARING (ФТ-011)", example = "PUBLIC_TRANSPORT")
        @Pattern(regexp = "WALK|PUBLIC_TRANSPORT|TAXI|CARSHARING|COMBINED", message = "допустимы WALK, PUBLIC_TRANSPORT, TAXI, CARSHARING, COMBINED")
        String transportPreference,

        @Schema(description = "Настройки индивидуального темпа (0.4): maxPointsPerDay 1–14, bufferMinutes 0–60, maxTransferMinutes 5–120")
        String paceSettings,

        @Schema(description = "Интересы. Необязательное поле", example = "[\"история\", \"еда\", \"прогулки\"]")
        @Size(max = 20, message = "не больше 20 интересов")
        List<@NotBlank(message = "интерес не должен быть пустым")
                @Size(max = 50, message = "интерес не длиннее 50 символов") String> interests,

        @Schema(description = "Явно скопировать отсутствующие параметры из сохранённого профиля")
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean applyTravelerProfileDefaults,

        @Min(1) @Max(50)
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Integer maxDailyWalkingKm
) {
    public CreateTripRequest(String title,String city,LocalDate startDate,LocalDate endDate,BigDecimal budget,
            Integer peopleCount,Integer adultsCount,Integer childrenCount,String currency,Pace pace,
            String transportPreference,String paceSettings,List<String> interests) {
        this(title,city,startDate,endDate,budget,peopleCount,adultsCount,childrenCount,currency,pace,transportPreference,
                paceSettings,interests,null,null);
    }
}
