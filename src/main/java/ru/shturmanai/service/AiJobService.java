package ru.shturmanai.service;

import ru.shturmanai.ai.Pace;
import ru.shturmanai.ai.PacePolicy;
import ru.shturmanai.ai.RouteGenerationRequest;
import ru.shturmanai.ai.RoutePreferences;
import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.JobType;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.TripRepository;
import ru.shturmanai.service.quota.QuotaService;
import ru.shturmanai.service.quota.QuotaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Service
public class AiJobService {

    private static final Logger log = LoggerFactory.getLogger(AiJobService.class);
    private static final List<AiJobStatus> ACTIVE = List.of(AiJobStatus.PENDING, AiJobStatus.RUNNING);
    private static final int MAX_ERROR_LENGTH = 2000;

    private final AiGenerationJobRepository jobRepository;
    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final TripService tripService;
    private final WeatherClient weatherClient;
    private final QuotaService quotaService;
    private final JsonMapper jsonMapper;

    public AiJobService(AiGenerationJobRepository jobRepository,
                        TripRepository tripRepository,
                        DayPlanRepository dayPlanRepository,
                        TripService tripService,
                        WeatherClient weatherClient,
                        QuotaService quotaService,
                        JsonMapper jsonMapper) {
        this.jobRepository = jobRepository;
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.tripService = tripService;
        this.weatherClient = weatherClient;
        this.quotaService = quotaService;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public AiGenerationJob createPending(Long userId, Long tripId, GenerateItineraryRequest request) {
        tripService.getOwnedEditable(userId, tripId);
        Trip trip = tripRepository.findByIdForUpdate(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));

        if (jobRepository.existsByTripIdAndStatusIn(tripId, ACTIVE))
            throw new ConflictException("Генерация маршрута уже выполняется");

        boolean regenerate = request != null && Boolean.TRUE.equals(request.regenerate());
        if (!regenerate && dayPlanRepository.existsByTripId(tripId))
            throw new ConflictException("Маршрут уже существует. Чтобы заменить его, укажи regenerate равный true");

        // Согласие на изменение (0.6, ГТ-039, КА-033): повторная генерация требует
        // подтверждения актуальной версии маршрута. Устаревшая версия — ROUTE_CHANGED.
        if (regenerate && request.expectedRouteVersion() != null
                && !request.expectedRouteVersion().equals(trip.getVersion())) {
            throw new RouteChangedException(
                    "Версия маршрута изменилась (ожидалась " + request.expectedRouteVersion()
                            + ", актуальная " + trip.getVersion() + "). Обнови данные и подтверди снова");
        }

        // Раздельные квоты (0.9, V5-09): полная генерация 2 за сутки без резерва,
        // частичное перестроение 5 за сутки и 20 за месяц с резервом в даты поездки.
        JobType jobType = regenerate ? JobType.PARTIAL : JobType.FULL;
        QuotaType quotaType = regenerate ? QuotaType.PARTIAL_REBUILD : QuotaType.FULL_GENERATION;
        boolean reserveAllowed = regenerate && reserveActive(trip);
        quotaService.consumeWithReserve(userId, quotaType, reserveAllowed);

        Pace pace = trip.getPace() == null ? Pace.MODERATE : trip.getPace();
        boolean withChildren = trip.getChildrenCount() > 0;
        int maxWalkingKm = 10;
        String paceSettings = trip.getPaceSettings();
        if (request != null && request.preferences() != null) {
            GenerateItineraryRequest.PreferencesRequest prefs = request.preferences();
            if (prefs.pace() != null) pace = prefs.pace();
            if (prefs.maxDailyWalkingKm() != null) maxWalkingKm = prefs.maxDailyWalkingKm();
            if (prefs.paceSettings() != null) {
                // Настройки индивидуального темпа из формы (0.4)
                GenerateItineraryRequest.PreferencesRequest.PaceSettings s = prefs.paceSettings();
                PacePolicy.IndividualSettings individual = new PacePolicy.IndividualSettings(
                        s.maxPointsPerDay(), s.bufferMinutes(), s.maxTransferMinutes()).clamped();
                if (!individual.isEmpty()) {
                    paceSettings = individual.toJson(jsonMapper);
                }
            }
        }

        RouteGenerationRequest aiRequest = new RouteGenerationRequest(
                trip.getId(), trip.getCity(), trip.getCityLatitude(), trip.getCityLongitude(),
                trip.getCityTimezone(), trip.getStartDate(), trip.getEndDate(),
                trip.getBudget(), trip.getPeopleCount(), trip.getAdultsCount(), trip.getChildrenCount(),
                trip.getCurrency(), trip.getInterests(),
                new RoutePreferences(pace, withChildren, maxWalkingKm, trip.getTransportPreference(),
                        PacePolicy.of(pace, paceSettings, jsonMapper)),
                regenerate, fetchWeather(trip));

        AiGenerationJob job = new AiGenerationJob();
        job.setTripId(tripId);
        job.setStatus(AiJobStatus.PENDING);
        job.setJobType(jobType);
        job.setRequestPayload(jsonMapper.writeValueAsString(aiRequest));
        if (trip.getStatus() == TripStatus.DRAFT) {
            trip.setStatus(TripStatus.PLANNING);
            // Сохраняем переход до чтения @Version в той же транзакции.
            tripRepository.flush();
        }
        job.setExpectedRouteVersion(trip.getVersion());
        return jobRepository.saveAndFlush(job);
    }

    /** Резерв путешественника (0.9): календарь поездки определяет право на резерв. */
    private boolean reserveActive(Trip trip) {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        boolean coversToday = !today.isBefore(trip.getStartDate()) && !today.isAfter(trip.getEndDate());
        return coversToday && trip.getStatus() != TripStatus.ARCHIVED
                && trip.getStatus() != TripStatus.CANCELED;
    }

    @Transactional(readOnly = true)
    public AiGenerationJob getOwned(Long userId, Long jobId) {
        AiGenerationJob job = jobRepository.findById(jobId).orElseThrow(() -> new NotFoundException("Задача не найдена"));
        tripRepository.findById(job.getTripId()).filter(t -> t.getOwnerId().equals(userId))
                .orElseThrow(() -> new NotFoundException("Задача не найдена"));
        return job;
    }

    public List<String> warningsOf(AiGenerationJob job) {
        if (job.getWarnings() == null || job.getWarnings().isBlank()) return List.of();
        return jsonMapper.readValue(job.getWarnings(), new TypeReference<List<String>>() {});
    }

    @Transactional
    public Optional<String> start(Long jobId) {
        AiGenerationJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null || job.getStatus() != AiJobStatus.PENDING) return Optional.empty();
        job.setStatus(AiJobStatus.RUNNING);
        job.setStartedAt(LocalDateTime.now(ZoneOffset.UTC));
        return Optional.of(job.getRequestPayload());
    }

    @Transactional
    public void fail(Long jobId, String message) { fail(jobId, message, null); }

    public void failWithReason(Long jobId, String reason, String rawResponse) { fail(jobId, reason, rawResponse); }

    @Transactional
    public void fail(Long jobId, String message, String rawResponse) {
        AiGenerationJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null || !ACTIVE.contains(job.getStatus())) return;
        job.setStatus(AiJobStatus.FAILED);
        job.setErrorMessage(message.length() > MAX_ERROR_LENGTH ? message.substring(0, MAX_ERROR_LENGTH) : message);
        if (rawResponse != null) job.setResponsePayload(rawResponse);
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
        tripRepository.findById(job.getTripId()).ifPresent(trip -> {
            if (trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.DRAFT);
        });
    }

    @Transactional
    public boolean failStale(Long jobId, Long tripId, String message) {
        Optional<Trip> trip = tripRepository.findByIdForUpdate(tripId);
        AiGenerationJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null || !ACTIVE.contains(job.getStatus())) return false;
        job.setStatus(AiJobStatus.FAILED);
        job.setErrorMessage(message);
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
        trip.ifPresent(t -> { if (t.getStatus() == TripStatus.PLANNING) t.setStatus(TripStatus.DRAFT); });
        return true;
    }

    private WeatherForecast fetchWeather(Trip trip) {
        try {
            WeatherForecast forecast = weatherClient.getForecast(
                    trip.getCityLatitude(), trip.getCityLongitude(),
                    trip.getStartDate(), trip.getEndDate());
            if (forecast == null) log.info("Погода для поездки {}: недоступна", trip.getId());
            else log.info("Погода для поездки {}: {} дней", trip.getId(), forecast.days().size());
            return forecast;
        } catch (Exception e) {
            log.warn("Погода для поездки {}: {}. AI продолжит без погоды", trip.getId(), e.getMessage());
            return null;
        }
    }
}
