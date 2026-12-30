package ru.shturmanai.service;

import ru.shturmanai.dto.response.DayResponse;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.DayWeatherRepository;
import ru.shturmanai.repository.RoutePointRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class DayService {

    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final DayWeatherRepository dayWeatherRepository;
    private final TripService tripService;

    public DayService(DayPlanRepository dayPlanRepository,
                    RoutePointRepository routePointRepository,
                    DayWeatherRepository dayWeatherRepository,
                    TripService tripService) {
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.dayWeatherRepository = dayWeatherRepository;
        this.tripService = tripService;
    }

    @Transactional(readOnly = true)
    public List<DayResponse> list(Long userId, Long tripId) {
        var trip=tripService.getOwned(userId, tripId);
        List<DayPlan> days = dayPlanRepository.findByTripIdOrderByDayNumber(tripId);
        if (days.isEmpty()) return List.of();
        List<Long> dayIds = days.stream().map(DayPlan::getId).toList();
        Map<Long, List<RoutePoint>> pointsByDay = routePointRepository
                .findByDayPlanIdInOrderByOrderIndex(dayIds).stream()
                .collect(Collectors.groupingBy(RoutePoint::getDayPlanId));
        Map<LocalDate, DayWeather> weatherByDate = dayWeatherRepository.findByTripIdOrderByDate(tripId).stream()
                .collect(Collectors.toMap(DayWeather::getDate, w -> w, (a, b) -> a));
        return days.stream()
                .map(day -> DayResponse.from(day,
                        pointsByDay.getOrDefault(day.getId(), List.of()),
                        weatherByDate.get(day.getDate()),trip.isRestDay(day.getDate())))
                .toList();
    }

    @Transactional(readOnly = true)
    public DayResponse get(Long userId, Long tripId, Long dayId) {
        var trip=tripService.getOwned(userId, tripId);
        DayPlan day = dayPlanRepository.findByIdAndTripId(dayId, tripId)
                .orElseThrow(() -> new NotFoundException("День не найден"));
        DayWeather weather = dayWeatherRepository.findByTripIdOrderByDate(tripId).stream()
                .filter(w -> w.getDate().equals(day.getDate())).findFirst().orElse(null);
        return DayResponse.from(day, routePointRepository.findByDayPlanIdOrderByOrderIndex(dayId), weather,trip.isRestDay(day.getDate()));
    }
}
