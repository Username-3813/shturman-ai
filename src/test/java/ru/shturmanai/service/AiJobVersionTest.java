package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.entity.JobType;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.TripRepository;
import ru.shturmanai.service.quota.QuotaService;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiJobVersionTest {
    private final TripRepository trips = mock(TripRepository.class);
    private final AiGenerationJobRepository jobs = mock(AiGenerationJobRepository.class);
    private final QuotaService quotas = mock(QuotaService.class);
    private final PlannerProfileService profiles = mock(PlannerProfileService.class);
    { when(profiles.current()).thenReturn(ru.shturmanai.ai.PlannerProfile.DEFAULT); }
    private final AiJobService service = new AiJobService(jobs, trips, mock(DayPlanRepository.class), mock(ru.shturmanai.repository.RoutePointRepository.class),
            mock(TripService.class), mock(QueueGuard.class), quotas, JsonMapper.builder().build(), 300, 600, profiles);

    private Trip loadTrip(TripStatus status) {
        Trip trip = new Trip();
        trip.setId(42L);
        trip.setOwnerId(7L);
        trip.setStatus(status);
        trip.setVersion(3L);
        trip.setStartDate(LocalDate.of(2027, 1, 10));
        trip.setEndDate(trip.getStartDate());
        when(trips.findByIdForUpdate(42L)).thenReturn(Optional.of(trip));
        return trip;
    }

    @Test
    void firstGenerationUsesVersionAfterPlanningTransition() {
        Trip trip = loadTrip(TripStatus.DRAFT);
        // Имитируем обновление @Version при первом flush после изменения статуса.
        Runnable flush = () -> {
            if (trip.getStatus() == TripStatus.PLANNING) trip.setVersion(4L);
        };
        doAnswer(call -> { flush.run(); return null; }).when(trips).flush();
        when(jobs.saveAndFlush(any(AiGenerationJob.class))).thenAnswer(call -> {
            flush.run();
            return call.getArgument(0);
        });

        AiGenerationJob job = service.createPending(7L, 42L, null);

        assertEquals(TripStatus.PLANNING, trip.getStatus());
        assertEquals(Long.valueOf(4L), trip.getVersion());
        assertEquals(trip.getVersion(), job.getExpectedRouteVersion());
    }

    @Test
    void fullRebuildUsesFullQuotaAndRequiresVersion() {
        loadTrip(TripStatus.READY);
        assertThrows(BadRequestException.class,
                () -> service.createPending(7L, 42L, new GenerateItineraryRequest(true, null, null)));
        verifyNoInteractions(quotas);
        LocalDate day = LocalDate.now(java.time.ZoneOffset.UTC);
        when(quotas.reserveFullGeneration(7L)).thenReturn(day);
        when(jobs.saveAndFlush(any(AiGenerationJob.class))).thenAnswer(call -> call.getArgument(0));
        var job = service.createPending(7L, 42L, new GenerateItineraryRequest(true, 3L, null));
        assertEquals(JobType.FULL, job.getJobType());
        assertEquals(day, job.getReservedQuotaDay());
        assertEquals(7L, job.getReservedQuotaUserId());
        verify(quotas).reserveFullGeneration(7L);
    }

    @Test
    void staleRebuildIsRejectedBeforeQuotaConsumption() {
        loadTrip(TripStatus.READY);
        var request = new GenerateItineraryRequest(true, 2L, null);
        assertThrows(RouteChangedException.class, () -> service.createPending(7L, 42L, request));
        verifyNoInteractions(quotas);
        verify(jobs, never()).saveAndFlush(any(AiGenerationJob.class));
    }
}
