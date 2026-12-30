package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.time.LocalTime;

@Schema(description = "Вставка подтверждённого посещения 2ГИС в расписание с проверкой версии маршрута")
public record AddPlaceRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_:@.-]{1,128}")
        String externalId,
        @NotNull @PositiveOrZero Long expectedRouteVersion,
        @NotNull LocalTime startTime,
        @NotNull LocalTime endTime,
        Boolean allowUnverifiedHours,
        Boolean allowRevisit
) {}
