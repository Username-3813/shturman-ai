package ru.shturmanai.service;

import ru.shturmanai.ai.AiJobRunner;
import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.dto.response.DayResponse;
import ru.shturmanai.dto.response.ItineraryResponse;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.repository.AiGenerationJobRepository;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Запуск генерации маршрута (ТЗ 5.0, ФТ-020, НФТ-059).
 * Приём задачи защищён идемпотентностью (НФТ-017…023, КА-016) и
 * ограничением очереди (НФТ-059): повтор с тем же Idempotency-Key
 * возвращает уже созданную задачу без повторного списания квоты.
 */
@Service
public class ItineraryService {

    private final AiJobService aiJobService;
    private final AiJobRunner aiJobRunner;
    private final AiGenerationJobRepository jobRepository;
    private final TripService tripService;
    private final DayService dayService;
    private final QueueGuard queueGuard;
    private final IdempotencyService idempotencyService;

    public ItineraryService(AiJobService aiJobService,
                            AiJobRunner aiJobRunner,
                            AiGenerationJobRepository jobRepository,
                            TripService tripService,
                            DayService dayService,
                            QueueGuard queueGuard,
                            IdempotencyService idempotencyService) {
        this.aiJobService = aiJobService;
        this.aiJobRunner = aiJobRunner;
        this.jobRepository = jobRepository;
        this.tripService = tripService;
        this.dayService = dayService;
        this.queueGuard = queueGuard;
        this.idempotencyService = idempotencyService;
    }

    public AiGenerationJob startGeneration(Long userId, Long tripId, GenerateItineraryRequest request,
                                           String idempotencyKey) {
        IdempotencyService.IdempotentResult<AiGenerationJob> result = idempotencyService.execute(
                userId, "POST:/trips/itinerary/generate", idempotencyKey, request, AiGenerationJob.class,
                () -> {
                    // НФТ-059: проверка вместимости очереди до создания задачи
                    queueGuard.checkCapacity();
                    AiGenerationJob job = aiJobService.createPending(userId, tripId, request);
                    try {
                        aiJobRunner.run(job.getId());
                    } catch (TaskRejectedException e) {
                        aiJobService.fail(job.getId(), "Очередь генерации переполнена");
                        throw new ru.shturmanai.exception.ExternalServiceException(
                                "Сервис генерации перегружен. Повтори позже");
                    }
                    return job;
                });
        return result.value();
    }

    /** Совместимость с прежним вызовом без ключа идемпотентности. */
    public AiGenerationJob startGeneration(Long userId, Long tripId, GenerateItineraryRequest request) {
        return startGeneration(userId, tripId, request, null);
    }

    @Transactional(readOnly = true)
    public ItineraryResponse getItinerary(Long userId, Long tripId) {
        Trip trip = tripService.getOwned(userId, tripId);
        List<DayResponse> days = dayService.list(userId, tripId);
        List<String> warnings = jobRepository
                .findFirstByTripIdAndStatusInOrderByIdDesc(tripId, List.of(AiJobStatus.SUCCEEDED, AiJobStatus.PARTIAL))
                .map(aiJobService::warningsOf)
                .orElse(List.of());
        return new ItineraryResponse(trip.getId(), trip.getStatus().name(), days, warnings);
    }
}
