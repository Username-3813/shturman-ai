package ru.shturmanai.service;

import ru.shturmanai.ai.Pace;
import ru.shturmanai.ai.PlanningConstraints;
import ru.shturmanai.ai.CatalogCandidates;
import ru.shturmanai.repository.RoutePointRepository;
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
import ru.shturmanai.exception.BadRequestException;
import org.springframework.beans.factory.annotation.Value;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.TripRepository;
import ru.shturmanai.service.quota.QuotaService;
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

    private static final List<AiJobStatus> ACTIVE = List.of(AiJobStatus.PENDING, AiJobStatus.RUNNING);
    private static final int MAX_ERROR_LENGTH = 2000;

    private final AiGenerationJobRepository jobRepository;
    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final TripService tripService;
    private final QueueGuard queueGuard;
    private final long queueTimeoutSeconds;
    private final long executionTimeoutSeconds;
    private final QuotaService quotaService;
    private final JsonMapper jsonMapper;

    public AiJobService(AiGenerationJobRepository jobRepository,
                        TripRepository tripRepository,
                        DayPlanRepository dayPlanRepository,
                        RoutePointRepository routePointRepository,
                        TripService tripService,
                        QueueGuard queueGuard,
                        QuotaService quotaService,
                        JsonMapper jsonMapper,
                        @Value("${app.generation.queue-timeout-seconds:300}") long queueTimeoutSeconds,
                        @Value("${app.ai.job-timeout-seconds:600}") long executionTimeoutSeconds) {
        this.jobRepository = jobRepository;
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.tripService = tripService;
        this.queueGuard = queueGuard;
        this.queueTimeoutSeconds = Math.max(1, queueTimeoutSeconds);
        this.executionTimeoutSeconds = Math.max(1, executionTimeoutSeconds);
        this.quotaService = quotaService;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public AiGenerationJob createPending(Long userId, Long tripId, GenerateItineraryRequest request) {
        queueGuard.checkCapacity();
        Trip trip = tripRepository.findByIdForUpdate(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        tripService.getOwnedEditable(userId, tripId);

        if (jobRepository.existsByTripIdAndStatusIn(tripId, ACTIVE))
            throw new ConflictException("Генерация маршрута уже выполняется");

        boolean regenerate = request != null && Boolean.TRUE.equals(request.regenerate());
        if (!regenerate && dayPlanRepository.existsByTripId(tripId))
            throw new ConflictException("Маршрут уже существует. Чтобы заменить его, укажи regenerate равный true");

        // Согласие на изменение (0.6, ГТ-039, КА-033): повторная генерация требует
        // подтверждения актуальной версии маршрута. Устаревшая версия — ROUTE_CHANGED.
        if (regenerate && request.expectedRouteVersion() == null) {
            throw new BadRequestException("Для повторной генерации требуется expectedRouteVersion");
        }
        if (regenerate
                && !request.expectedRouteVersion().equals(trip.getVersion())) {
            throw new RouteChangedException(
                    "Версия маршрута изменилась (ожидалась " + request.expectedRouteVersion()
                            + ", актуальная " + trip.getVersion() + "). Обнови данные и подтверди снова");
        }

        var existingPoints = routePointRepository.findByDayPlanTripIdOrderByOrder(tripId);
        if (regenerate && existingPoints.stream().anyMatch(ru.shturmanai.entity.RoutePoint::isVisited))
            throw new ConflictException("Полное перестроение удалило бы посещённые точки. Требуется отдельное изменение маршрута");
        var planning = request == null ? null : request.planning();
        var arrival = planning == null ? trip.getArrivalTime() : planning.arrivalTime();
        var departure = planning == null ? trip.getDepartureTime() : planning.departureTime();
        if (trip.getStartDate().equals(trip.getEndDate()) && arrival != null && departure != null
                && !arrival.isBefore(departure)) throw new BadRequestException("Время отъезда должно быть позже прибытия");
        var required = new java.util.LinkedHashSet<String>();
        for (var point : existingPoints) if (point.isRequiredPlace()) required.add(point.getDgisId());
        if (planning != null && planning.requiredPlaceIds() != null) required.addAll(planning.requiredPlaceIds());
        if (required.size() > CatalogCandidates.MAX_CANDIDATES || required.stream().anyMatch(
                id -> id == null || !id.matches("[A-Za-z0-9_:@.-]{1,128}")))
            throw new BadRequestException("Некорректный набор обязательных мест");
        var constraints = new PlanningConstraints(arrival, departure, List.copyOf(required),
                planning != null && Boolean.TRUE.equals(planning.allowRevisit()));

        // Этот endpoint заменяет весь маршрут, поэтому даже regenerate=true — FULL.
        // Частичное перестроение будет отдельной операцией со своим набором дней.
        java.time.LocalDate reservedDay = quotaService.reserveFullGeneration(userId);

        Pace pace = trip.getPace() == null ? Pace.MODERATE : trip.getPace();
        boolean withChildren = trip.getChildrenCount() > 0;
        int maxWalkingKm = trip.getMaxDailyWalkingKm();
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
                regenerate, null, constraints);

        AiGenerationJob job = new AiGenerationJob();
        job.setTripId(tripId);
        job.setStatus(AiJobStatus.PENDING);
        job.setJobType(JobType.FULL);
        if (reservedDay != null) {
            job.setReservedQuotaDay(reservedDay);
            job.setReservedQuotaUserId(userId);
        }
        job.setRequestPayload(jsonMapper.writeValueAsString(aiRequest));
        if (trip.getStatus() == TripStatus.DRAFT) {
            trip.setStatus(TripStatus.PLANNING);
            // Сохраняем переход до чтения @Version в той же транзакции.
            tripRepository.flush();
        }
        job.setExpectedRouteVersion(trip.getVersion());
        return jobRepository.saveAndFlush(job);
    }

    @Transactional(readOnly = true)
    public List<String> visitedIds(Long ownerId, java.util.Collection<String> candidateIds) {
        return candidateIds.isEmpty() ? List.of() : routePointRepository.findVisitedIds(ownerId, candidateIds);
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

    public record ClaimedJob(Long id, String payload, Long userId) { }

    /** Атомарный захват старейшей зафиксированной задачи, общий лимит для всех worker. */
    @Transactional
    public Optional<ClaimedJob> claimNext() {
        if (!queueGuard.hasWorkerSlot()) return Optional.empty();
        var ref = jobRepository.findFirstByStatusOrderByCreatedAtAscIdAsc(AiJobStatus.PENDING).orElse(null);
        if (ref == null) return Optional.empty();
        Trip trip = tripRepository.findByIdForUpdate(ref.getTripId()).orElse(null);
        AiGenerationJob job = jobRepository.findByIdForUpdate(ref.getId()).orElse(null);
        if (trip == null || job == null || job.getStatus() != AiJobStatus.PENDING) return Optional.empty();
        if (pendingExpired(job)) {
            finishFailed(job, trip, "QUEUE_TIMEOUT: превышено время ожидания задачи", null);
            return Optional.empty();
        }
        if (!trip.getStatus().isRouteEditable()
                || !java.util.Objects.equals(job.getExpectedRouteVersion(), trip.getVersion())) {
            finishFailed(job, trip, "ROUTE_CHANGED: поездка изменена до запуска генерации", null);
            return Optional.empty();
        }
        job.setStatus(AiJobStatus.RUNNING);
        job.setStartedAt(now());
        // Резерв сохраняется до применения результата или завершения без результата.
        return Optional.of(new ClaimedJob(job.getId(), job.getRequestPayload(), trip.getOwnerId()));
    }

    @Transactional(readOnly = true)
    public void requireCurrent(Long jobId) {
        AiGenerationJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null || job.getStatus() != AiJobStatus.RUNNING) {
            throw new RouteChangedException("JOB_NOT_RUNNING: задача больше не исполняется");
        }
        if (executionExpired(job)) throw new RouteChangedException("JOB_TIMEOUT: истёк срок исполнения");
        if (tripRepository.findById(job.getTripId())
                .filter(t -> t.getStatus().isRouteEditable())
                .filter(t -> java.util.Objects.equals(t.getVersion(), job.getExpectedRouteVersion())).isEmpty()) {
            throw new RouteChangedException("ROUTE_CHANGED: поездка изменилась во время генерации");
        }
    }

    @Transactional
    public void fail(Long jobId, String message) { fail(jobId, message, null); }

    @Transactional
    public void fail(Long jobId, String message, String rawResponse) {
        Long tripId = jobRepository.findTripId(jobId).orElse(null);
        if (tripId == null) return;
        Trip trip = tripRepository.findByIdForUpdate(tripId).orElse(null);
        AiGenerationJob job = jobRepository.findByIdForUpdate(jobId).orElse(null);
        if (job == null || !ACTIVE.contains(job.getStatus())) return;
        finishFailed(job, trip, message, rawResponse);
    }

    /** Кандидаты timeout могут устареть; состояние и срок проверяются повторно под блокировками. */
    @Transactional
    public boolean failExpired(Long jobId, Long tripId) {
        Trip trip = tripRepository.findByIdForUpdate(tripId).orElse(null);
        AiGenerationJob job = jobRepository.findByIdForUpdate(jobId).orElse(null);
        if (job == null) return false;
        if (job.getStatus() == AiJobStatus.PENDING && pendingExpired(job)) {
            finishFailed(job, trip, "QUEUE_TIMEOUT: превышено время ожидания задачи", null);
            return true;
        }
        if (job.getStatus() == AiJobStatus.RUNNING && executionExpired(job)) {
            // Не отправляем запрос повторно: факт вызова поставщика пока не сверяется с журналом расходов.
            finishFailed(job, trip, "JOB_TIMEOUT: превышено время исполнения задачи", null);
            return true;
        }
        return false;
    }

    @Transactional(readOnly = true)
    public List<AiGenerationJobRepository.JobRef> expiredCandidates() {
        LocalDateTime time = now();
        var result = new java.util.ArrayList<>(jobRepository.findByStatusAndCreatedAtLessThanEqual(
                AiJobStatus.PENDING, time.minusSeconds(queueTimeoutSeconds)));
        result.addAll(jobRepository.findByStatusAndStartedAtLessThanEqual(
                AiJobStatus.RUNNING, time.minusSeconds(executionTimeoutSeconds)));
        return result;
    }

    public boolean executionExpired(AiGenerationJob job) {
        return job.getStartedAt() == null || !job.getStartedAt().plusSeconds(executionTimeoutSeconds).isAfter(now());
    }

    private boolean pendingExpired(AiGenerationJob job) {
        return !job.getCreatedAt().plusSeconds(queueTimeoutSeconds).isAfter(now());
    }

    private void finishFailed(AiGenerationJob job, Trip trip, String message, String rawResponse) {
        releaseResultReservation(job);
        job.setStatus(AiJobStatus.FAILED);
        String reason = message == null ? "Ошибка генерации" : message;
        job.setErrorMessage(reason.length() > MAX_ERROR_LENGTH ? reason.substring(0, MAX_ERROR_LENGTH) : reason);
        if (rawResponse != null) job.setResponsePayload(rawResponse);
        job.setFinishedAt(now());
        if (trip != null && trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.DRAFT);
    }

    /** Вызывается под блокировкой строки job в транзакции завершения. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void releaseResultReservation(AiGenerationJob job) {
        if (job.getReservedQuotaDay() == null) return;
        quotaService.releaseFullGeneration(job.getReservedQuotaUserId(), job.getReservedQuotaDay());
        job.setReservedQuotaDay(null);
        job.setReservedQuotaUserId(null);
    }

    /** Применённый результат учитывается в периоде принятия, повтор не создаёт расход. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void completeResultReservation(AiGenerationJob job) {
        if (job.getReservedQuotaDay() == null) return;
        quotaService.completeFullGeneration(job.getReservedQuotaUserId(), job.getReservedQuotaDay());
        job.setReservedQuotaDay(null);
        job.setReservedQuotaUserId(null);
    }

    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
}
