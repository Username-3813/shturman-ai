package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.BudgetResponse;
import ru.shturmanai.dto.response.ExpenseResponse;
import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.BudgetState;
import ru.shturmanai.entity.Expense;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ForbiddenException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.BudgetSnapshotRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.ExpenseRepository;
import ru.shturmanai.service.BudgetRecalculator.BudgetCalculation;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Бюджет поездки по ТЗ 5.0 (раздел 0.5): пороги 90/100/110%, известные и
 * неизвестные статьи, фактические расходы, подтверждение владельца при
 * превышении до 10%. Просмотр доступен участникам, изменения — только
 * владельцу (0.7). Бюджетный модуль не зависит от UI (11.4).
 */
@Service
public class BudgetService {

    private final TripAccessService accessService;
    private final BudgetRecalculator recalculator;
    private final BudgetSnapshotRepository snapshotRepository;
    private final DayPlanRepository dayPlanRepository;
    private final ExpenseRepository expenseRepository;
    private final AuditService auditService;
    private final JsonMapper jsonMapper;

    public BudgetService(TripAccessService accessService,
                         BudgetRecalculator recalculator,
                         BudgetSnapshotRepository snapshotRepository,
                         DayPlanRepository dayPlanRepository,
                         ExpenseRepository expenseRepository,
                         AuditService auditService,
                         JsonMapper jsonMapper) {
        this.accessService = accessService;
        this.recalculator = recalculator;
        this.snapshotRepository = snapshotRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.expenseRepository = expenseRepository;
        this.auditService = auditService;
        this.jsonMapper = jsonMapper;
    }

    /** Просмотр бюджета — доступен владельцу и участникам (0.7). */
    @Transactional
    public BudgetResponse get(Long userId, Long tripId) {
        accessService.readable(userId, tripId);
        BudgetCalculation calc = recalculator.recalculateDetailed(tripId, false);
        return toResponse(calc);
    }

    /** Принудительный пересчёт — только владелец (0.7). */
    @Transactional
    public BudgetResponse recalculate(Long userId, Long tripId) {
        accessService.editable(userId, tripId);
        return toResponse(recalculator.recalculateDetailed(tripId, true));
    }

    /**
     * Подтверждение владельца при ORANGE (0.5: «Запросить подтверждение владельца»,
     * V5-05). При RED подтверждение не проходит: нужно изменение условий
     * и пересчёт, до этого маршрут остаётся черновиком.
     */
    @Transactional
    public BudgetResponse confirm(Long userId, Long tripId) {
        Trip trip = accessService.editable(userId, tripId);
        BudgetCalculation calc = recalculator.recalculateDetailed(tripId, true);
        if (calc.state() == BudgetState.RED) {
            throw new BadRequestException(
                    "Превышение более 10%: подтверждение не проходит, измените условия маршрута");
        }
        if (calc.state() == BudgetState.ORANGE) {
            trip.setBudgetConfirmedAt(java.time.LocalDateTime.now(ZoneOffset.UTC));
            auditService.record(userId, ru.shturmanai.entity.AuditEvent.ActorType.USER,
                    "BUDGET_EXCEED_CONFIRMED", "TRIP", tripId,
                    Map.of("state", calc.state().name()));
        }
        return toResponse(calc);
    }

    // ------------------------------------------------------------------
    // Фактические расходы (0.5: владелец вводит, исправляет и удаляет)
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ExpenseResponse> expenses(Long userId, Long tripId) {
        accessService.readable(userId, tripId);
        return expenseRepository.findByTripIdOrderByCreatedAtDesc(tripId).stream()
                .map(ExpenseResponse::from)
                .toList();
    }

    @Transactional
    public ExpenseResponse addExpense(Long userId, Long tripId, ExpenseRequest request, Expense.ExpenseSource source) {
        Trip trip = accessService.editable(userId, tripId);
        if (request.amount() == null || request.amount().signum() <= 0) {
            throw new BadRequestException("Сумма расхода должна быть положительной");
        }
        Expense expense = new Expense();
        expense.setTripId(tripId);
        expense.setCategory(request.category());
        expense.setAmount(request.amount().setScale(2, java.math.RoundingMode.HALF_UP));
        expense.setCurrency(trip.getCurrency());
        expense.setNote(request.note());
        expense.setSource(source);
        expense.setCreatedBy(userId);
        if (request.dayPlanId() != null) {
            expense.setDay(dayPlanRepository.findByIdAndTripId(request.dayPlanId(), tripId)
                    .orElseThrow(() -> new NotFoundException("День не найден")));
        }
        expenseRepository.save(expense);
        auditService.record(userId, ru.shturmanai.entity.AuditEvent.ActorType.USER,
                "EXPENSE_ADDED", "TRIP", tripId,
                Map.of("expenseId", expense.getId(), "amount", expense.getAmount(),
                        "category", expense.getCategory().name(), "source", source.name()));
        recalculator.recalculate(tripId, false);
        return ExpenseResponse.from(expense);
    }

    @Transactional
    public ExpenseResponse updateExpense(Long userId, Long tripId, Long expenseId, ExpenseRequest request) {
        accessService.editable(userId, tripId);
        Expense expense = expenseRepository.findByIdAndTripId(expenseId, tripId)
                .orElseThrow(() -> new NotFoundException("Расход не найден"));
        if (request.category() != null) expense.setCategory(request.category());
        if (request.amount() != null) {
            if (request.amount().signum() <= 0) {
                throw new BadRequestException("Сумма расхода должна быть положительной");
            }
            expense.setAmount(request.amount().setScale(2, java.math.RoundingMode.HALF_UP));
        }
        if (request.note() != null) expense.setNote(request.note());
        recalculator.recalculate(tripId, false);
        return ExpenseResponse.from(expense);
    }

    @Transactional
    public void deleteExpense(Long userId, Long tripId, Long expenseId) {
        accessService.editable(userId, tripId);
        Expense expense = expenseRepository.findByIdAndTripId(expenseId, tripId)
                .orElseThrow(() -> new NotFoundException("Расход не найден"));
        expenseRepository.delete(expense);
        recalculator.recalculate(tripId, false);
    }

    // ------------------------------------------------------------------

    private BudgetResponse toResponse(BudgetCalculation calc) {
        BudgetSnapshot snapshot = calc.snapshot();
        Map<String, Object> details = jsonMapper.readValue(snapshot.getDetails(),
                new TypeReference<Map<String, Object>>() {
                });
        Map<String, BigDecimal> planned = castMoney(details.get("plannedByCategory"));
        Map<String, BigDecimal> fact = castMoney(details.get("factByCategory"));
        Map<String, Integer> unknown = castInt(details.get("unknownByCategory"));
        int knownArticles = ((Number) details.getOrDefault("knownArticles", 0)).intValue();
        int unknownArticles = ((Number) details.getOrDefault("unknownArticles", 0)).intValue();
        BigDecimal forecast = castOne(details.get("forecast"));
        BigDecimal factTotal = castOne(details.get("factTotal"));
        List<String> warnings = castStrings(details.get("warnings"));

        return new BudgetResponse(
                snapshot.getTripId(),
                snapshot.getTotalBudget(),
                snapshot.getPlannedExpenses(),
                snapshot.getRemaining(),
                snapshot.getRemaining().signum() < 0,
                calc.state().name(),
                calc.state().label(),
                calc.requiresOwnerConfirmation(),
                planned,
                fact,
                unknown,
                factTotal,
                forecast,
                knownArticles,
                unknownArticles,
                String.valueOf(details.getOrDefault("knownShares", "")),
                warnings,
                snapshot.getCalculatedAt().toInstant(ZoneOffset.UTC));
    }

    @SuppressWarnings("unchecked")
    private Map<String, BigDecimal> castMoney(Object value) {
        if (!(value instanceof Map<?, ?> raw)) return Map.of();
        Map<String, BigDecimal> result = new java.util.LinkedHashMap<>();
        raw.forEach((k, v) -> result.put(String.valueOf(k), v == null ? BigDecimal.ZERO
                : new BigDecimal(String.valueOf(v))));
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> castInt(Object value) {
        if (!(value instanceof Map<?, ?> raw)) return Map.of();
        Map<String, Integer> result = new java.util.LinkedHashMap<>();
        raw.forEach((k, v) -> result.put(String.valueOf(k), v == null ? 0
                : ((Number) v).intValue()));
        return result;
    }

    private BigDecimal castOne(Object value) {
        return value == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(value));
    }

    @SuppressWarnings("unchecked")
    private List<String> castStrings(Object value) {
        if (!(value instanceof List<?> raw)) return List.of();
        return raw.stream().map(String::valueOf).toList();
    }

    /** Запрос фактического расхода (0.5: сумма, категория и день показываются владельцу). */
    public record ExpenseRequest(
            ru.shturmanai.entity.BudgetCategory category,
            BigDecimal amount,
            Long dayPlanId,
            String note) {
    }

    /** Проверка прав: расходы меняет только владелец (0.7). */
    public void assertOwner(Long userId, Long tripId) {
        Trip trip = accessService.readable(userId, tripId);
        if (!trip.getOwnerId().equals(userId)) {
            throw new ForbiddenException("Изменять расходы может только владелец поездки");
        }
    }
}
