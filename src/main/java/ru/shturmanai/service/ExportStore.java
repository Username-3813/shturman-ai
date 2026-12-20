package ru.shturmanai.service;

import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.ExportFile;
import ru.shturmanai.entity.ExportStatus;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.export.PdfExportData;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.ExportFileRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class ExportStore {

    private static final String NOT_FOUND = "Экспорт не найден";

    private final ExportFileRepository exportFileRepository;
    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final BudgetRecalculator budgetRecalculator;
    private final JsonMapper jsonMapper;

    public ExportStore(ExportFileRepository exportFileRepository,
                       TripRepository tripRepository,
                       DayPlanRepository dayPlanRepository,
                       RoutePointRepository routePointRepository,
                       BudgetRecalculator budgetRecalculator,
                       JsonMapper jsonMapper) {
        this.exportFileRepository = exportFileRepository;
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.budgetRecalculator = budgetRecalculator;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public ExportFile createPending(Long userId, Long tripId) {
        ExportFile file = new ExportFile();
        file.setTripId(tripId);
        file.setType("PDF");
        file.setStatus(ExportStatus.PENDING);
        file.setCreatedBy(userId);
        return exportFileRepository.saveAndFlush(file);
    }

    @Transactional(readOnly = true)
    public ExportFile getOwned(Long userId, Long exportId) {
        ExportFile file = exportFileRepository.findById(exportId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        tripRepository.findById(file.getTripId())
                .filter(trip -> trip.getOwnerId().equals(userId))
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        return file;
    }

    @Transactional
    public Optional<PdfExportData> loadData(Long exportId) {
        ExportFile file = exportFileRepository.findById(exportId).orElse(null);
        if (file == null || file.getStatus() != ExportStatus.PENDING) {
            return Optional.empty();
        }
        Trip trip = tripRepository.findById(file.getTripId()).orElse(null);
        if (trip == null) {
            return Optional.empty();
        }

        List<DayPlan> days = dayPlanRepository.findByTripIdOrderByDayNumber(trip.getId());
        Map<Long, List<RoutePoint>> pointsByDay = days.isEmpty()
                ? Map.of()
                : routePointRepository
                .findByDayPlanIdInOrderByOrderIndex(days.stream().map(DayPlan::getId).toList())
                .stream().collect(Collectors.groupingBy(RoutePoint::getDayPlanId));

        List<PdfExportData.Day> exportDays = days.stream()
                .map(day -> new PdfExportData.Day(
                        day.getDayNumber(), day.getDate(), day.getTitle(), day.getSummary(),
                        pointsByDay.getOrDefault(day.getId(), List.of()).stream()
                                .map(point -> new PdfExportData.Point(
                                        point.getStartTime(), point.getEndTime(), point.getName(),
                                        point.getAddress(), point.getCostEstimate(),
                                        transportText(point), point.getTransportMinutes(),
                                        point.getTransportCost()))
                                .toList()))
                .toList();

        BudgetSnapshot budget = budgetRecalculator.recalculate(trip.getId(), false);
        Map<String, BigDecimal> byCategory = jsonMapper.readValue(
                budget.getDetails(), new TypeReference<Map<String, BigDecimal>>() {
                });

        return Optional.of(new PdfExportData(
                trip.getId(), file.getId(), trip.getTitle(), trip.getCity(),
                trip.getStartDate(), trip.getEndDate(), trip.getPeopleCount(), trip.getInterests(),
                exportDays, budget.getTotalBudget(), budget.getPlannedExpenses(), budget.getRemaining(),
                byCategory));
    }

    /**
     * Текстовое описание переезда от предыдущей точки для PDF.
     */
    private String transportText(RoutePoint point) {
        if (point.getTransportMode() == null) return null;
        StringBuilder sb = new StringBuilder(modeLabel(point.getTransportMode()));
        if (point.getTransportMinutes() != null) sb.append(", ").append(point.getTransportMinutes()).append(" мин");
        if (point.getTransportCost() != null && point.getTransportCost().signum() > 0)
            sb.append(", ").append(point.getTransportCost().setScale(0, java.math.RoundingMode.HALF_UP).toPlainString()).append(" руб.");
        if (point.getTransportNote() != null && !point.getTransportNote().isBlank())
            sb.append(" (").append(truncate(point.getTransportNote(), 60)).append(")");
        return sb.toString();
    }

    private static String modeLabel(TransportMode mode) {
        return switch (mode) {
            case WALK -> "Пешком";
            case METRO -> "Метро";
            case BUS -> "Автобус";
            case TROLLEY -> "Троллейбус";
            case TRAM -> "Трамвай";
            case TAXI -> "Такси";
            case CAR -> "На машине";
            case TRAIN -> "Электричка";
            case BIKE -> "Велосипед";
            case OTHER -> "Транспорт";
        };
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }

    @Transactional
    public void markReady(Long exportId, String path) {
        exportFileRepository.findById(exportId).ifPresent(file -> {
            file.setStatus(ExportStatus.READY);
            file.setFilePath(path);
        });
    }

    @Transactional
    public void markFailed(Long exportId) {
        exportFileRepository.findById(exportId).ifPresent(file -> {
            if (file.getStatus() == ExportStatus.PENDING) {
                file.setStatus(ExportStatus.FAILED);
            }
        });
    }
}