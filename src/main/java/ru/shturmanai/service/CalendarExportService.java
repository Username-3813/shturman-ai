package ru.shturmanai.service;

import ru.shturmanai.export.IcsCalendarBuilder;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Экспорт маршрута в iCalendar (.ics): дни как события «на весь день»,
 * точки с временем — отдельные события в таймзоне города поездки.
 */
@Service
public class CalendarExportService {

    private final TripService tripService;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final IcsCalendarBuilder icsCalendarBuilder;

    public CalendarExportService(TripService tripService,
                                 DayPlanRepository dayPlanRepository,
                                 RoutePointRepository routePointRepository,
                                 IcsCalendarBuilder icsCalendarBuilder) {
        this.tripService = tripService;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.icsCalendarBuilder = icsCalendarBuilder;
    }

    @Transactional(readOnly = true)
    public IcsFile buildForTrip(Long userId, Long tripId) {
        Trip trip = tripService.getOwned(userId, tripId);
        List<DayPlan> days = dayPlanRepository.findByTripIdOrderByDayNumber(tripId);
        Map<Long, List<RoutePoint>> pointsByDay = days.isEmpty() ? Map.of()
                : routePointRepository.findByDayPlanIdInOrderByOrderIndex(
                        days.stream().map(DayPlan::getId).toList()).stream()
                .collect(Collectors.groupingBy(RoutePoint::getDayPlanId));
        String content = icsCalendarBuilder.build(trip, days, pointsByDay, Instant.now());
        return new IcsFile(fileName(trip), content);
    }

    public record IcsFile(String fileName, String content) {
    }

    /**
     * Имя файла календаря из названия поездки («Выходные в Казани.ics»),
     * чтобы в загрузках было понятно, чей это маршрут. Символы, запрещённые
     * в именах файлов ОС, заменяются пробелом; пустое название → «Маршрут».
     */
    static String fileName(Trip trip) {
        String raw = trip.getTitle() == null || trip.getTitle().isBlank()
                ? "Маршрут" : trip.getTitle().strip();
        String cleaned = raw.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) cleaned = "Маршрут";
        if (cleaned.length() > 80) cleaned = cleaned.substring(0, 80).trim();
        return cleaned + ".ics";
    }
}
