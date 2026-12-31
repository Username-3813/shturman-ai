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

    private static final int TRIP_LIMIT_DEFAULT = 5;
    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = 14;

    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final GeocodingClient geocodingClient;
    private final BudgetRecalculator budgetRecalculator;
    private final TripAccessService accessService;
    private final SettingsService settingsService;
    private final TravelerProfileService travelerProfiles;

    public TripService(TripRepository tripRepository,
                    DayPlanRepository dayPlanRepository,
                    GeocodingClient geocodingClient,
                    BudgetRecalculator budgetRecalculator,
                    TripAccessService accessService,
                    SettingsService settingsService, TravelerProfileService travelerProfiles) {
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.geocodingClient = geocodingClient;
        this.budgetRecalculator = budgetRecalculator;
        this.accessService = accessService;
        this.settingsService = settingsService;
        this.travelerProfiles=travelerProfiles;
    }

    @Transactional
    public Trip create(Long userId, CreateTripRequest request) {
        return createWithLocation(userId,request,()->geocodingClient.geocode(request.city()));
    }

    /** Только серверный снимок геокодированных данных, никогда координаты из HTTP-запроса. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Trip createFromPublication(Long userId, CreateTripRequest request, GeocodeResult location) {
        if(location==null || !request.city().equals(location.city()))
            throw new ConflictException("Город снимка не подтверждён");
        return createWithLocation(userId,request,()->location);
    }

    private Trip createWithLocation(Long userId, CreateTripRequest request, java.util.function.Supplier<GeocodeResult> location) {
        if(request.currency()!=null && !"RUB".equalsIgnoreCase(request.currency().trim())) throw new BadRequestException("Поддерживается только RUB");
        validateDates(request.startDate(), request.endDate());
        validateDuration(request.startDate(), request.endDate());
        tripRepository.lockOwnerForCreation(userId);
        validateTripLimit(userId);
        int adults = request.adultsCount() != null ? request.adultsCount() : request.peopleCount();
        int children = request.childrenCount() != null ? request.childrenCount() : 0;
        if(adults<1 || children<0 || (long)adults+children>20) throw new BadRequestException("В группе от 1 до 20 человек, минимум один взрослый");
        // Только явное копирование. Уже созданная поездка не меняется вместе с профилем.
        var defaults=Boolean.TRUE.equals(request.applyTravelerProfileDefaults())?travelerProfiles.defaults(userId):null;
        if(request.maxDailyWalkingKm()!=null && (request.maxDailyWalkingKm()<1 || request.maxDailyWalkingKm()>50))
            throw new BadRequestException("maxDailyWalkingKm: от 1 до 50");
        GeocodeResult geo = location.get();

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
        // Состав группы: взрослые и дети по отдельности (ФТ-065, ГТ-054)
        trip.setAdultsCount(adults);
        trip.setChildrenCount(children);
        trip.normalizeGroup();
        if(trip.getPeopleCount()>20) throw new BadRequestException("В группе не больше 20 человек");
        trip.setCurrency(request.currency() == null ? "RUB" : request.currency().trim().toUpperCase(java.util.Locale.ROOT));
        trip.setPace(request.pace()!=null?request.pace().normalized():
                defaults!=null && defaults.pace()!=null?defaults.pace():ru.shturmanai.ai.Pace.MODERATE);
        trip.setTransportPreference(request.transportPreference()!=null?request.transportPreference():
                defaults!=null && defaults.transportPreference()!=null?defaults.transportPreference().name():null);
        trip.setPaceSettings(request.paceSettings());
        trip.setInterests(cleanInterests(request.interests()!=null?request.interests():defaults==null?null:defaults.favoriteLabels()));
        if(request.maxDailyWalkingKm()!=null) trip.setMaxDailyWalkingKm(request.maxDailyWalkingKm());
        else if(defaults!=null && defaults.maxDailyWalkingKm()!=null) trip.setMaxDailyWalkingKm(defaults.maxDailyWalkingKm());
        trip.setStatus(TripStatus.DRAFT);
        return tripRepository.save(trip);
    }

    /** Продолжительность поездки 1–14 дней (ФТ-006, V5-02). */
    private void validateDuration(LocalDate startDate, LocalDate endDate) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1;
        if (days < MIN_DAYS || days > MAX_DAYS) {
            throw new BadRequestException(
                    "Продолжительность поездки должна быть от " + MIN_DAYS + " до " + MAX_DAYS + " дней, сейчас: " + days);
        }
    }

    /** Лимит активных поездок (ФТ-008): по умолчанию 5 в статусах DRAFT, PLANNING, READY, ACTIVE. */
    private void validateTripLimit(Long userId) {
        long limit = settingsService.getInt("app.trips.max-active", TRIP_LIMIT_DEFAULT);
        long active = tripRepository.countByOwnerIdAndStatusIn(userId, EDITABLE_STATUSES);
        if (active >= limit) {
            throw new ru.shturmanai.exception.ConflictException(
                    "Достигнут лимит активных поездок (" + limit + "). Заверши или удали одну из них");
        }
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
        return tripRepository.findVisibleByUserId(userId, PageRequest.of(page, size, order));
    }

    /** Просмотр: владелец или участник (0.7); посторонний получает 404 (НФТ-027). */
    @Transactional(readOnly = true)
    public Trip getOwned(Long userId, Long tripId) {
        return accessService.readable(userId, tripId);
    }

    /** Owner only, including archived trips for delete, share revocation and exports. */
    @Transactional(readOnly = true)
    public Trip requireOwner(Long userId, Long tripId) {
        return accessService.editable(userId, tripId);
    }

    /** Изменение маршрута: только владелец в редактируемом статусе (0.7, НФТ-001). */
    @Transactional(readOnly = true)
    public Trip getOwnedEditable(Long userId, Long tripId) {
        Trip trip = accessService.editable(userId, tripId);
        if (!EDITABLE_STATUSES.contains(trip.getStatus())) {
            throw new BusinessRuleException(
                    "В статусе " + trip.getStatus() + " маршрут редактировать нельзя");
        }
        return trip;
    }

    /** Вызывать из транзакции записи: сначала блокировка поездки, затем правка её точек. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Trip lockOwnedEditable(Long userId, Long tripId) {
        tripRepository.findByIdForUpdate(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        return getOwnedEditable(userId, tripId);
    }

    @Transactional
public Trip update(Long userId, Long tripId, UpdateTripRequest request) {
    Trip trip = requireOwner(userId, tripId);

    boolean hasChanges = request.title() != null || request.city() != null
            || request.startDate() != null || request.endDate() != null
            || request.budget() != null || request.peopleCount() != null
            || request.adultsCount() != null || request.childrenCount() != null
            || request.currency() != null || request.pace() != null
            || request.transportPreference() != null || request.paceSettings() != null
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

    boolean changesBookingContext = request.city()!=null
            || (request.startDate()!=null && !request.startDate().equals(trip.getStartDate()))
            || (request.endDate()!=null && !request.endDate().equals(trip.getEndDate()))
            || (request.peopleCount()!=null && request.peopleCount()!=trip.getPeopleCount())
            || (request.adultsCount()!=null && request.adultsCount()!=trip.getAdultsCount())
            || (request.childrenCount()!=null && request.childrenCount()!=trip.getChildrenCount())
            || request.pace()!=null || request.paceSettings()!=null || request.transportPreference()!=null;
    if (changesBookingContext && dayPlanRepository.hasFixedTimes(tripId))
        throw new ConflictException("Сначала сними фиксацию времени посещений");
    if (!trip.restDays().isEmpty() && ((request.startDate()!=null && !request.startDate().equals(trip.getStartDate()))
            || (request.endDate()!=null && !request.endDate().equals(trip.getEndDate())) || request.city()!=null))
        throw new ConflictException("Сначала очисти настройку дней отдыха");
    if (changesBookingContext && (trip.hasLogisticsBookings() || dayPlanRepository.hasPointBookings(tripId)))
        throw new ConflictException("Сначала пересмотри билеты и бронирования перед изменением параметров поездки");

    if(trip.getDailyPlanning()!=null && (request.startDate()!=null && !request.startDate().equals(trip.getStartDate())
            || request.endDate()!=null && !request.endDate().equals(trip.getEndDate())
            || request.childrenCount()!=null && request.childrenCount()!=trip.getChildrenCount()
            || request.city()!=null && !request.city().equals(trip.getCity())
            || dayPlanRepository.existsByTripId(tripId) && (request.pace()!=null || request.paceSettings()!=null || request.transportPreference()!=null)))
        throw new ConflictException("Сначала пересмотри дневные ограничения поездки");

    if (trip.getLogistics()!=null && (request.city()!=null || request.startDate()!=null || request.endDate()!=null))
        throw new ConflictException("Сначала сбрось приватные параметры проживания и переездов");
    if (trip.getLogistics()!=null && dayPlanRepository.existsByTripId(tripId)
            && (request.pace()!=null || request.paceSettings()!=null || request.transportPreference()!=null))
        throw new ConflictException("Сначала сбрось логистику или перестрой маршрут с новыми параметрами");

    if (request.city() != null || request.interests() != null) trip.setSearchHints(null);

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
    validateDuration(startDate, endDate);
    if (startDate.equals(endDate) && trip.getArrivalTime() != null && trip.getDepartureTime() != null
            && !trip.getArrivalTime().isBefore(trip.getDepartureTime()))
        throw new BadRequestException("Для однодневной поездки время отъезда должно быть позже прибытия");
    adjustDays(trip, startDate, endDate);
    trip.setStartDate(startDate);
    trip.setEndDate(endDate);

    if (request.budget() != null) {
        trip.setBudget(request.budget());
    }
    // Изменение состава группы требует пересчёта бюджета (ФТ-068, ГТ-054)
    if (request.adultsCount() != null && request.adultsCount() >= 1) {
        trip.setAdultsCount(request.adultsCount());
    }
    if (request.childrenCount() != null && request.childrenCount() >= 0) {
        trip.setChildrenCount(request.childrenCount());
    }
    if (request.adultsCount() != null || request.childrenCount() != null) {
        trip.normalizeGroup();
        if(trip.getPeopleCount()>20) throw new BadRequestException("В группе не больше 20 человек");
    } else if (request.peopleCount() != null) {
        int adults=request.peopleCount()-trip.getChildrenCount();
        if(adults<1) throw new BadRequestException("В группе должен быть хотя бы один взрослый");
        trip.setAdultsCount(adults);
        trip.normalizeGroup();
        if(trip.getPeopleCount()>20) throw new BadRequestException("В группе не больше 20 человек");
    }
    if (request.currency() != null && !request.currency().isBlank()) {
        if(!"RUB".equalsIgnoreCase(request.currency().trim()) || !"RUB".equals(trip.getCurrency()))
            throw new BadRequestException("Валюта поездки не меняется автоматически");
        trip.setCurrency("RUB");
    }
    if (request.pace() != null) {
        trip.setPace(request.pace().normalized());
        trip.touchRoute();
    }
    if (request.transportPreference() != null) {
        trip.setTransportPreference(request.transportPreference());
    }
    if (request.paceSettings() != null) {
        trip.setPaceSettings(request.paceSettings());
    }
    if (request.interests() != null) {
        trip.setInterests(cleanInterests(request.interests()));
    }
    if (request.status() != null && request.status() != trip.getStatus()) {
        changeStatus(trip, request.status());
    }

    Trip saved = tripRepository.saveAndFlush(trip);
    if (request.budget() != null || request.adultsCount() != null || request.childrenCount() != null
            || request.peopleCount() != null) {
        budgetRecalculator.recalculate(saved.getId(), false);
    }
    return saved;
    }

    @Transactional
    public Trip archive(Long userId, Long tripId) {
        Trip trip = requireOwner(userId, tripId);
        changeStatus(trip, ARCHIVED);
        return tripRepository.saveAndFlush(trip);
    }

    @Transactional
    public void delete(Long userId, Long tripId) {
        Trip trip = requireOwner(userId, tripId);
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