package ru.shturmanai.service;

import ru.shturmanai.dto.response.BudgetResponse;
import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.repository.BudgetSnapshotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.Map;

@Service
public class BudgetService {

    private final TripService tripService;
    private final BudgetRecalculator recalculator;
    private final BudgetSnapshotRepository snapshotRepository;
    private final JsonMapper jsonMapper;

    public BudgetService(TripService tripService,
                         BudgetRecalculator recalculator,
                         BudgetSnapshotRepository snapshotRepository,
                         JsonMapper jsonMapper) {
        this.tripService = tripService;
        this.recalculator = recalculator;
        this.snapshotRepository = snapshotRepository;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public BudgetResponse get(Long userId, Long tripId) {
        tripService.getOwned(userId, tripId);
        BudgetSnapshot snapshot = snapshotRepository.findFirstByTripIdOrderByIdDesc(tripId)
                .orElseGet(() -> recalculator.recalculate(tripId, true));
        return toResponse(snapshot);
    }

    @Transactional
    public BudgetResponse recalculate(Long userId, Long tripId) {
        tripService.getOwned(userId, tripId);
        return toResponse(recalculator.recalculate(tripId, true));
    }

    private BudgetResponse toResponse(BudgetSnapshot snapshot) {
        Map<String, BigDecimal> byCategory = jsonMapper.readValue(
                snapshot.getDetails(), new TypeReference<Map<String, BigDecimal>>() {
                });
        return new BudgetResponse(
                snapshot.getTripId(),
                snapshot.getTotalBudget(),
                snapshot.getPlannedExpenses(),
                snapshot.getRemaining(),
                snapshot.getRemaining().signum() < 0,
                byCategory,
                snapshot.getCalculatedAt().toInstant(ZoneOffset.UTC));
    }
}