package ru.shturmanai.dto.response;

import ru.shturmanai.entity.RoutePoint;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;

@Schema(description = "Точка маршрута")
public record PointResponse(
        Long id,
        Long dayId,
        String type,
        String name,
        String description,
        String address,
        BigDecimal latitude,
        BigDecimal longitude,
        @Schema(type = "string", example = "10:00") @JsonFormat(pattern = "HH:mm") LocalTime startTime,
        @Schema(type = "string", example = "12:00") @JsonFormat(pattern = "HH:mm") LocalTime endTime,
        Integer durationMinutes,
        @Schema(description = "Переезд от предыдущей точки (для первой точки дня null)") TransportResponse transportFromPrevious,
        @Schema(description = "Цена посещения. null для неизвестной цены, 0 для бесплатного входа") BigDecimal costEstimate,
        @Schema(description = "Порядок в дне, начиная с 1") int orderIndex,
        @Schema(description = "Источник: AI, SERVER, USER, EXTERNAL") String source,
        BigDecimal confidence,
        Instant createdAt,
        Instant updatedAt,
        @Schema(description = "Версия для оптимистичной блокировки") Long version,
        @Schema(description = "ID объекта 2ГИС, null если источник не подтверждён сервером") String dgisId,
        @Schema(description = "Время принятия снимка каталога сервером (UTC)") Instant catalogVerifiedAt,
        boolean requiredPlace,
        boolean visited,
        @Schema(description = "Интервал посещения сверялся с расписанием 2ГИС в момент планирования") boolean openingHoursChecked,
        Instant openingHoursVerifiedAt,
        String openingHoursStatus,
        boolean pinned,
        boolean manualTransport,
        String exposure, PriceResponse visitPrice, boolean visitBooked, boolean transportBooked, boolean fixedTime
) {
    public record PriceResponse(String quality,String unit,BigDecimal childRate,String source,
                                String reference,java.time.LocalDate checkedOn,String currency,java.util.List<ru.shturmanai.entity.AgeRate> ageRates) {
        public static PriceResponse from(ru.shturmanai.entity.PriceTerms terms,ru.shturmanai.entity.CostSource source,String currency) {
            return new PriceResponse(terms.getQuality().name(),terms.getUnit().name(),terms.getChildRate(),
                    source==null || terms.getQuality()==ru.shturmanai.entity.PriceTerms.Quality.UNKNOWN?null:source.name(),
                    terms.getReference(),terms.getCheckedOn(),currency,terms.getAgeRates());
        }
    }

    public static PointResponse from(RoutePoint point) {
        return new PointResponse(
                point.getId(),
                point.getDayPlanId(),
                point.getType().name(),
                point.getName(),
                point.getDescription(),
                point.getAddress(),
                point.getLatitude(),
                point.getLongitude(),
                point.getStartTime(),
                point.getEndTime(),
                point.getDurationMinutes(),
                TransportResponse.from(point),
                point.getCostEstimate(),
                point.getOrderIndex(),
                point.getSource().name(),
                point.getConfidence(),
                point.getCreatedAt().toInstant(ZoneOffset.UTC),
                point.getUpdatedAt().toInstant(ZoneOffset.UTC),
                point.getVersion(), point.getDgisId(),
                point.getCatalogVerifiedAt() == null ? null : point.getCatalogVerifiedAt().toInstant(ZoneOffset.UTC),
                point.isRequiredPlace(), point.isVisited(), point.isOpeningHoursChecked(),
                point.getOpeningHoursVerifiedAt()==null?null:point.getOpeningHoursVerifiedAt().toInstant(ZoneOffset.UTC),
                ru.shturmanai.ai.OpeningWindowSnapshot.status(point,java.time.LocalDateTime.now(ZoneOffset.UTC)),
                point.isPinned(), point.isManualTransport(), point.getExposure().name(), PriceResponse.from(point.getVisitPrice(),point.getCostSource(),point.getCurrency()), point.hasVisitBooking(), point.hasTransportBooking(), point.isFixedTime());
    }

    @Schema(description = "Переезд от предыдущей точки маршрута")
    public record TransportResponse(
            @Schema(description = "Вид транспорта: WALK, METRO, BUS, TROLLEY, TRAM, TAXI, CAR, TRAIN, BIKE, OTHER") String mode,
            @Schema(description = "Время в пути в минутах") Integer minutes,
            @Schema(description = "Цена проезда. null при отсутствии данных, такси и авто за группу") BigDecimal cost,
            @Schema(description = "Подсказка как добираться") String note, PriceResponse price
    ) {
        public static TransportResponse from(RoutePoint point) {
            if (point.getTransportMode() == null) return null;
            return new TransportResponse(
                    point.getTransportMode().name(),
                    point.getTransportMinutes(),
                    point.getTransportCost(),
                    point.getTransportNote(),PriceResponse.from(point.getLegPrice(),point.getTransportCostSource(),point.getCurrency()));
        }
    }
}