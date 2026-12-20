package ru.shturmanai.dto.response;

import ru.shturmanai.entity.Trip;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

@Schema(description = "Поездка")
public record TripResponse(
        Long id,
        String title,
        String city,
        @Schema(description = "Широта центра города") BigDecimal cityLatitude,
        @Schema(description = "Долгота центра города") BigDecimal cityLongitude,
        @Schema(description = "Таймзона города", example = "Europe/Moscow") String cityTimezone,
        LocalDate startDate,
        LocalDate endDate,
        @Schema(description = "Бюджет, рубли") BigDecimal budget,
        int peopleCount,
        List<String> interests,
        @Schema(description = "Статус", example = "DRAFT") String status,
        @Schema(description = "Создана, UTC") Instant createdAt,
        @Schema(description = "Обновлена, UTC") Instant updatedAt,
        @Schema(description = "Версия для оптимистичной блокировки") Long version
) {
    public static TripResponse from(Trip trip) {
        return new TripResponse(
                trip.getId(),
                trip.getTitle(),
                trip.getCity(),
                trip.getCityLatitude(),
                trip.getCityLongitude(),
                trip.getCityTimezone(),
                trip.getStartDate(),
                trip.getEndDate(),
                trip.getBudget(),
                trip.getPeopleCount(),
                trip.getInterests(),
                trip.getStatus().name(),
                trip.getCreatedAt().toInstant(ZoneOffset.UTC),
                trip.getUpdatedAt().toInstant(ZoneOffset.UTC),
                trip.getVersion());
    }
}