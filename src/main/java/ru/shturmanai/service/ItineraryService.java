package ru.shturmanai.service;

import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.service.auth.AccountRiskService;
import ru.shturmanai.dto.response.DayResponse;
import ru.shturmanai.dto.response.ItineraryResponse;
import ru.shturmanai.dto.response.GenerateJobResponse;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.exception.ForbiddenException;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.repository.AiGenerationJobRepository;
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
    private final AiGenerationJobRepository jobRepository;
    private final TripService tripService;
    private final DayService dayService;
    private final SwitchService switchService;
    private final IdempotencyService idempotencyService;
    private final AccountRiskService risks;

    public ItineraryService(AiJobService aiJobService,
                            AiGenerationJobRepository jobRepository,
                            TripService tripService,
                            DayService dayService,
                            SwitchService switchService,
                            IdempotencyService idempotencyService, AccountRiskService risks) {
        this.aiJobService = aiJobService;
        this.jobRepository = jobRepository;
        this.tripService = tripService;
        this.dayService = dayService;
        this.switchService = switchService;
        this.idempotencyService = idempotencyService;
        this.risks = risks;
    }

    public GenerateJobResponse startGeneration(Long userId, Long tripId, GenerateItineraryRequest request,
                                               String idempotencyKey) {
        return startGeneration(userId,tripId,request,idempotencyKey,null);
    }

    public GenerateJobResponse startPublicationAdaptation(Long userId,Long tripId,GenerateItineraryRequest request,
                                                          String idempotencyKey,String templateCity) {
        return startGeneration(userId,tripId,request,idempotencyKey,java.util.Objects.requireNonNull(templateCity));
    }

    private GenerateJobResponse startGeneration(Long userId,Long tripId,GenerateItineraryRequest request,
                                                String idempotencyKey,String templateCity) {
        // Повтор должен пройти актуальную проверку доступа, но не проверку вместимости или статуса.
        Trip trip = tripService.getOwned(userId, tripId);
        if (!userId.equals(trip.getOwnerId())) throw new ForbiddenException("Генерация доступна владельцу поездки");
        risks.requireEligible(userId);
        return idempotencyService.execute(userId, templateCity==null?"POST:/trips/itinerary/generate":"POST:/trips/publication-template/adapt", idempotencyKey,
                new IdempotencyService.TargetRequest(tripId, request), GenerateJobResponse.class, 202,
                () -> {
                    switchService.requireEnabled(ServiceSwitch.Service.GENERATION);
                    AiGenerationJob job = templateCity==null?aiJobService.createPending(userId, tripId, request)
                            :aiJobService.createPending(userId,tripId,request,templateCity);
                    // Никакого запуска в транзакции: worker читает только зафиксированные PENDING.
                    return GenerateJobResponse.from(job, aiJobService.warningsOf(job));
                }).value();
    }

    public GenerateJobResponse startPartialRebuild(Long userId, Long tripId,
            ru.shturmanai.dto.request.PartialRebuildRequest request, String idempotencyKey) {
        Trip trip = tripService.getOwned(userId, tripId);
        if (!userId.equals(trip.getOwnerId())) throw new ForbiddenException("Перестроение доступно владельцу поездки");
        risks.requireEligible(userId);
        return idempotencyService.execute(userId, "POST:/trips/itinerary/rebuild", idempotencyKey,
                new IdempotencyService.TargetRequest(tripId, request), GenerateJobResponse.class, 202,
                () -> {
                    switchService.requireEnabled(ServiceSwitch.Service.GENERATION);
                    AiGenerationJob job = aiJobService.createPartialPending(userId, tripId, request);
                    return GenerateJobResponse.from(job, aiJobService.warningsOf(job));
                }).value();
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
