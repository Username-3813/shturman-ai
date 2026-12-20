package ru.shturmanai.service;

import ru.shturmanai.ai.AiJobRunner;
import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.dto.response.DayResponse;
import ru.shturmanai.dto.response.ItineraryResponse;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.repository.AiGenerationJobRepository;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ItineraryService {

    private final AiJobService aiJobService;
    private final AiJobRunner aiJobRunner;
    private final AiGenerationJobRepository jobRepository;
    private final TripService tripService;
    private final DayService dayService;

    public ItineraryService(AiJobService aiJobService,
                            AiJobRunner aiJobRunner,
                            AiGenerationJobRepository jobRepository,
                            TripService tripService,
                            DayService dayService) {
        this.aiJobService = aiJobService;
        this.aiJobRunner = aiJobRunner;
        this.jobRepository = jobRepository;
        this.tripService = tripService;
        this.dayService = dayService;
    }

    public AiGenerationJob startGeneration(Long userId, Long tripId, GenerateItineraryRequest request) {
        AiGenerationJob job = aiJobService.createPending(userId, tripId, request);
        try {
            aiJobRunner.run(job.getId());
        } catch (TaskRejectedException e) {
            aiJobService.fail(job.getId(), "Очередь генерации переполнена");
            throw new ExternalServiceException("Сервис генерации перегружен. Повтори позже");
        }
        return job;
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