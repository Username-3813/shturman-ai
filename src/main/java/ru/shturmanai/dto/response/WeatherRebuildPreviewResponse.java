package ru.shturmanai.dto.response;

import java.time.*;
import java.util.List;
import java.util.UUID;

/** Только описание будущего изменения. Не является разрешением на запись маршрута. */
public record WeatherRebuildPreviewResponse(UUID previewId, Long tripId, Long routeVersion,
                                            Instant createdAt, Instant expiresAt, boolean forecastAvailable,
                                            List<Risk> risks, List<Alternative> alternatives, List<String> warnings) {
    public record Risk(Long dayId, Long pointId, LocalDate date, String name, String exposure,
                       LocalTime start, LocalTime end, List<String> reasons,
                       boolean incompleteForecast, boolean protectedPoint) {}
    public record Alternative(Long dayId, Long pointId, String previousName, String dgisId, String name,
                              String address, LocalTime start, LocalTime end) {}
}
