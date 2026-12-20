package ru.shturmanai.service;

import ru.shturmanai.dto.request.CreateTripRequest;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.integration.geocoding.GeocodeResult;
import ru.shturmanai.integration.geocoding.GeocodingClient;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.TripRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.request.UpdateTripRequest;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ConflictException;

import java.util.Map;

import static ru.shturmanai.entity.TripStatus.ACTIVE;
import static ru.shturmanai.entity.TripStatus.ARCHIVED;
import static ru.shturmanai.entity.TripStatus.CANCELED;
import static ru.shturmanai.entity.TripStatus.COMPLETED;
import static ru.shturmanai.entity.TripStatus.DRAFT;
import static ru.shturmanai.entity.TripStatus.PLANNING;
import static ru.shturmanai.entity.TripStatus.READY;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

@Service
public class TripService {

    private static final Set<TripStatus> EDITABLE_STATUSES = Set.of(DRAFT, PLANNING, READY, ACTIVE);
    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> SORT_FIELDS = Set.of("createdAt", "startDate", "title");
    private static final Map<TripStatus, Set<TripStatus>> MANUAL_TRANSITIONS = Map.of(
        DRAFT, Set.of(CANCELED),
        PLANNING, Set.of(CANCELED),
        READY, Set.of(ACTIVE, CANCELED),
        ACTIVE, Set.of(COMPLETED, CANCELED),
        COMPLETED, Set.of(ARCHIVED, CANCELED),
        CANCELED, Set.of(ARCHIVED),
        ARCHIVED, Set.of());

    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final GeocodingClient geocodingClient;
    private final BudgetRecalculator budgetRecalculator;

    public TripService(TripRepository tripRepository,
                    DayPlanRepository dayPlanRepository,
                    GeocodingClient geocodingClient,
                    BudgetRecalculator budgetRecalculator) {
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.geocodingClient = geocodingClient;
        this.budgetRecalculator = budgetRecalculator;
    }

    @Transactional
    public Trip create(Long userId, CreateTripRequest request) {
        validateDates(request.startDate(), request.endDate());
        GeocodeResult geo = geocodingClient.geocode(request.city());

        Trip trip = new Trip();
        trip.setOwnerId(userId);
        trip.setTitle(request.title().trim());
        trip.setCity(geo.city());
        trip.setCityLatitude(geo.latitude());
        trip.setCityLongitude(geo.longitude());
        trip.setCityTimezone(geo.timezone());
        trip.setStartDate(request.startDate());
        trip.setEndDate(request.endDate());
        trip.setBudget(request.budget());
        trip.setPeopleCount(request.peopleCount());
        trip.setInterests(cleanInterests(request.interests()));
        trip.setStatus(TripStatus.DRAFT);
        return tripRepository.save(trip);
    }

    @Transactional(readOnly = true)
    public Page<Trip> list(Long userId, int page, int size, String sort) {
        if (page < 0) {
            throw new BadRequestException("Номер страницы не может быть отрицательным");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Размер страницы должен быть от 1 до " + MAX_PAGE_SIZE);
        }
        Sort order = parseSort(sort).and(Sort.by("id"));
        return tripRepository.findByOwnerId(userId, PageRequest.of(page, size, order));
    }

    @Transactional(readOnly = true)
    public Trip getOwned(Long userId, Long tripId) {
        return tripRepository.findById(tripId)
                .filter(trip -> trip.getOwnerId().equals(userId))
                .orElseThrow(() -> new NotFoundException("Поездка не найдена"));
    }

    @Transactional(readOnly = true)
    public Trip getOwnedEditable(Long userId, Long tripId) {
        Trip trip = getOwned(userId, tripId);
        if (!EDITABLE_STATUSES.contains(trip.getStatus())) {
            throw new BusinessRuleException(
                    "В статусе " + trip.getStatus() + " маршрут редактировать нельзя");
        }
        return trip;
    }

    @Transactional
public Trip update(Long userId, Long tripId, UpdateTripRequest request) {
    Trip trip = getOwned(userId, tripId);

    boolean hasChanges = request.title() != null || request.city() != null
            || request.startDate() != null || request.endDate() != null
            || request.budget() != null || request.peopleCount() != null
            || request.interests() != null || request.status() != null;
    if (!hasChanges) {
        throw new BadRequestException("Укажи хотя бы одно поле для изменения");
    }
    if (!request.version().equals(trip.getVersion())) {
        throw new ConflictException("Поездка уже изменена. Обнови данные и повтори действие");
    }
    if (trip.getStatus() == ARCHIVED) {
        throw new BusinessRuleException("Архивную поездку нельзя изменить");
    }

    if (request.title() != null) {
        String title = request.title().trim();
        if (title.isEmpty()) {
            throw new BadRequestException("Название не должно быть пустым");
        }
        trip.setTitle(title);
    }

    if (request.city() != null) {
        if (request.city().isBlank()) {
            throw new BadRequestException("Город не должен быть пустым");
        }
        GeocodeResult geo = geocodingClient.geocode(request.city());
        trip.setCity(geo.city());
        trip.setCityLatitude(geo.latitude());
        trip.setCityLongitude(geo.longitude());
        trip.setCityTimezone(geo.timezone());
    }

    LocalDate startDate = request.startDate() != null ? request.startDate() : trip.getStartDate();
    LocalDate endDate = request.endDate() != null ? request.endDate() : trip.getEndDate();
    validateDates(startDate, endDate);
    adjustDays(trip, startDate, endDate);
    trip.setStartDate(startDate);
    trip.setEndDate(endDate);

    if (request.budget() != null) {
        trip.setBudget(request.budget());
    }
    if (request.peopleCount() != null) {
        trip.setPeopleCount(request.peopleCount());
    }
    if (request.interests() != null) {
        trip.setInterests(cleanInterests(request.interests()));
    }
    if (request.status() != null && request.status() != trip.getStatus()) {
        changeStatus(trip, request.status());
    }

    Trip saved = tripRepository.saveAndFlush(trip);
    if (request.budget() != null || request.peopleCount() != null) {
        budgetRecalculator.recalculate(saved.getId(), false);
    }
    return saved;
    }

    @Transactional
    public Trip archive(Long userId, Long tripId) {
        Trip trip = getOwned(userId, tripId);
        changeStatus(trip, ARCHIVED);
        return tripRepository.saveAndFlush(trip);
    }

    @Transactional
    public void delete(Long userId, Long tripId) {
        Trip trip = getOwned(userId, tripId);
        tripRepository.delete(trip);
    }

    private void validateDates(LocalDate startDate, LocalDate endDate) {
        if (endDate.isBefore(startDate)) {
            throw new BadRequestException("Дата окончания не может быть раньше даты начала");
        }
    }

    private List<String> cleanInterests(List<String> interests) {
        if (interests == null) {
            return List.of();
        }
        return interests.stream().map(s -> s.trim()).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private Sort parseSort(String sort) {
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        if (!SORT_FIELDS.contains(field)) {
            throw new BadRequestException("Недопустимое поле сортировки. Разрешены: createdAt, startDate, title");
        }
        Sort.Direction direction = Sort.Direction.ASC;
        if (parts.length > 1) {
            String value = parts[1].trim();
            if (value.equalsIgnoreCase("desc")) {
                direction = Sort.Direction.DESC;
            } else if (!value.equalsIgnoreCase("asc")) {
                throw new BadRequestException("Направление сортировки: asc или desc");
            }
        }
        return Sort.by(direction, field);
    }

    private void changeStatus(Trip trip, TripStatus target) {
    Set<TripStatus> allowed = MANUAL_TRANSITIONS.getOrDefault(trip.getStatus(), Set.of());
    if (!allowed.contains(target)) {
        throw new BusinessRuleException(
                "Недопустимый переход статуса: " + trip.getStatus() + " в " + target);
    }
    trip.setStatus(target);
    }
    private void adjustDays(Trip trip, LocalDate newStart, LocalDate newEnd) {
        if (newStart.equals(trip.getStartDate()) && newEnd.equals(trip.getEndDate())) {
            return;
        }
        List<DayPlan> days = dayPlanRepository.findByTripIdOrderByDayNumber(trip.getId());
        if (days.isEmpty()) {
            return;
        }

        long outside = days.stream()
                .filter(day -> day.getDate().isBefore(newStart) || day.getDate().isAfter(newEnd))
                .count();
        if (outside > 0) {
            throw new BusinessRuleException("Новые даты не покрывают дни маршрута. Дней вне диапазона: "
                    + outside + ". Удали эти дни или выбери другие даты");
        }

        if (!newStart.equals(trip.getStartDate())) {
            days.forEach(day -> day.setDayNumber(-day.getDayNumber()));
            dayPlanRepository.saveAllAndFlush(days);
            days.forEach(day -> day.setDayNumber((int) ChronoUnit.DAYS.between(newStart, day.getDate()) + 1));
            dayPlanRepository.saveAllAndFlush(days);
        }
    }
}