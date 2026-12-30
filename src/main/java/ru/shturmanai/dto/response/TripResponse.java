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
        @Schema(description = "Всего человек: взрослые + дети") int peopleCount,
        @Schema(description = "Взрослые (ТЗ 0.3)") int adultsCount,
        @Schema(description = "Дети (ТЗ 0.3)") int childrenCount,
        @Schema(description = "Код валюты (ФТ-007)") String currency,
        @Schema(description = "Темп: SLOW, MODERATE, INTENSE, INDIVIDUAL (ТЗ 0.4)") String pace,
        @Schema(description = "Предпочтительный транспорт (ФТ-011)") String transportPreference,
        @Schema(description = "Настройки индивидуального темпа (0.4)") String paceSettings,
        @Schema(description = "Состояние бюджета 0.5: GREEN, YELLOW, ORANGE, RED") String budgetState,
        List<String> interests,
        @Schema(description = "Статус", example = "DRAFT") String status,
        @Schema(description = "Роль текущего пользователя: OWNER, PARTICIPANT или null для постороннего") String myRole,
        @Schema(description = "Создана, UTC") Instant createdAt,
        @Schema(description = "Обновлена, UTC") Instant updatedAt,
        @Schema(description = "Версия для оптимистичной блокировки") Long version,
        java.time.LocalTime arrivalTime,
        java.time.LocalTime departureTime,
        int maxDailyWalkingKm, List<LocalDate> restDays
) {
    public static TripResponse from(Trip trip) {
        return from(trip, null);
    }

    public static TripResponse from(Trip trip, ru.shturmanai.entity.TripMemberRole myRole) {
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
                trip.getAdultsCount(),
                trip.getChildrenCount(),
                trip.getCurrency(),
                trip.getPace() == null ? "MODERATE" : trip.getPace().normalized().name(),
                trip.getTransportPreference(),
                trip.getPaceSettings(),
                trip.getBudgetState() == null ? null : trip.getBudgetState().name(),
                trip.getInterests(),
                trip.getStatus().name(),
                myRole == null ? null : myRole.name(),
                trip.getCreatedAt().toInstant(ZoneOffset.UTC),
                trip.getUpdatedAt().toInstant(ZoneOffset.UTC),
                trip.getVersion(), trip.getArrivalTime(), trip.getDepartureTime(), trip.getMaxDailyWalkingKm(), trip.restDays());
    }
}
