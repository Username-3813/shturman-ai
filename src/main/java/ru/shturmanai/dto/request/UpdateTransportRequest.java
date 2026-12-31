package ru.shturmanai.dto.request;

import ru.shturmanai.ai.TransportMode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

@Schema(description = "Редактирование дороги от предыдущей точки маршрута. " +
        "mode = null означает «убрать дорогу» — остальные поля игнорируются")
public record UpdateTransportRequest(
        @Schema(description = "Вид транспорта: WALK, METRO, BUS, TROLLEY, TRAM, TAXI, CAR, TRAIN, BIKE, OTHER. " +
                "null — участок дороги удаляется", example = "METRO")
        TransportMode mode,

        @Schema(description = "Время в пути в минутах, от 1 до 480", example = "15")
        Integer minutes,

        @Schema(description = "Такси и авто за группу, остальное за человека. null при неизвестной цене, 0 за бесплатный проезд", example = "60")
        @DecimalMin(value = "0", message = "Стоимость проезда не может быть отрицательной")
        @Digits(integer = 10, fraction = 2, message = "Стоимость проезда — слишком большое число")
        BigDecimal cost,

        @Schema(description = "Подсказка как добираться, до 255 символов", example = "метро до ст. «Кремлёвская», потом 5 минут пешком")
        @Size(max = 255, message = "Подсказка не длиннее 255 символов")
        String note,
        @jakarta.validation.constraints.PositiveOrZero Long expectedRouteVersion
) {
    public UpdateTransportRequest(TransportMode mode,Integer minutes,BigDecimal cost,String note) {
        this(mode,minutes,cost,note,null);
    }
}
