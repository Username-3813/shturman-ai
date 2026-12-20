package ru.shturmanai.service;

import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.entity.BudgetCategory;
import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.BudgetState;
import ru.shturmanai.entity.Expense;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.BudgetSnapshotRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.ExpenseRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Расчёт бюджета по правилам ТЗ 5.0 (раздел 0.5, 8.1, приложение Д, ГТ-054…056).
 *
 * <ul>
 *   <li>статья — посещение, переезд или интервал питания; хранится ставка,
 *       единица тарификации и источник (CostSource);</li>
 *   <li>PER_PERSON: ставка × взрослые; при детях без подтверждённой детской
 *       ставки детская часть остаётся неизвестной (ФТ-066, ГТ-055);</li>
 *   <li>PER_GROUP (такси/машина): ставка × число машин, на группу целиком (ФТ-067);</li>
 *   <li>каждая статья округляется один раз до копеек по HALF_UP (ГТ-056);</li>
 *   <li>состояние бюджета по порогам 90/100/110% без округления процентов (0.5, V5-05);</li>
 *   <li>факт вводится владельцем; остаток = бюджет − факт; прогноз = факт +
 *       ещё не оплаченные плановые расходы (0.5);</li>
 *   <li>при неполных данных показываются известные статьи и число неизвестных
 *       («Известно 7 из 9 статей»), COST_UNKNOWN; обещать соблюдение бюджета
 *       при неполном расчёте нельзя.</li>
 * </ul>
 */
@Service
public class BudgetRecalculator {

    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");

    private final TripRepository tripRepository;
    private final RoutePointRepository routePointRepository;
    private final DayPlanRepository dayPlanRepository;
    private final ExpenseRepository expenseRepository;
    private final BudgetSnapshotRepository snapshotRepository;
    private final JsonMapper jsonMapper;

    public BudgetRecalculator(TripRepository tripRepository,
                              RoutePointRepository routePointRepository,
                              DayPlanRepository dayPlanRepository,
                              ExpenseRepository expenseRepository,
                              BudgetSnapshotRepository snapshotRepository,
                              JsonMapper jsonMapper) {
        this.tripRepository = tripRepository;
        this.routePointRepository = routePointRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.expenseRepository = expenseRepository;
        this.snapshotRepository = snapshotRepository;
        this.jsonMapper = jsonMapper;
    }

    /** Результат пересчёта: снимок + состояние бюджета для интерфейса. */
    public record BudgetCalculation(BudgetSnapshot snapshot, BudgetState state,
                                    boolean requiresOwnerConfirmation) {
    }

    @Transactional
    public BudgetSnapshot recalculate(Long tripId, boolean force) {
        return recalculateDetailed(tripId, force).snapshot();
    }

    @Transactional
    public BudgetCalculation recalculateDetailed(Long tripId, boolean force) {
        Trip trip = tripRepository.findById(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));

        // Плановые статьи: посещения + переезды между точками
        Map<String, CategoryTotal> plannedByCategory = calculatePlanned(trip);
        // Фактические расходы, введённые владельцем
        List<Expense> expenses = expenseRepository.findByTripIdOrderByCreatedAtDesc(tripId);
        Map<String, BigDecimal> factByCategory = new LinkedHashMap<>();
        for (BudgetCategory category : BudgetCategory.values()) {
            factByCategory.put(category.name(), BigDecimal.ZERO.setScale(2));
        }
        BigDecimal factTotal = BigDecimal.ZERO;
        for (Expense expense : expenses) {
            factByCategory.merge(expense.getCategory().name(),
                    expense.getAmount(), BigDecimal::add);
            factTotal = factTotal.add(expense.getAmount());
        }

        // Известные плановые суммы и число неизвестных статей
        BigDecimal plannedKnown = BigDecimal.ZERO;
        int knownArticles = 0;
        int unknownArticles = 0;
        Map<String, BigDecimal> plannedByCategoryKnown = new LinkedHashMap<>();
        Map<String, Integer> unknownByCategory = new LinkedHashMap<>();
        for (BudgetCategory category : BudgetCategory.values()) {
            CategoryTotal total = plannedByCategory.getOrDefault(
                    category.name(), new CategoryTotal(BigDecimal.ZERO, 0, 0));
            plannedByCategoryKnown.put(category.name(), total.known().setScale(2, RoundingMode.HALF_UP));
            unknownByCategory.put(category.name(), total.unknownCount());
            plannedKnown = plannedKnown.add(total.known());
            knownArticles += total.knownCount();
            unknownArticles += total.unknownCount();
        }
        plannedKnown = plannedKnown.min(MAX_AMOUNT).setScale(2, RoundingMode.HALF_UP);
        factTotal = factTotal.min(MAX_AMOUNT).setScale(2, RoundingMode.HALF_UP);

        // Прогноз = факт + ещё не оплаченные плановые расходы (0.5, без двойного учёта)
        BigDecimal forecast = factTotal.add(plannedKnown).min(MAX_AMOUNT).setScale(2, RoundingMode.HALF_UP);

        // Состояние бюджета сравнивает прогноз с лимитом (0.5, ГТ-056)
        BudgetState state = BudgetState.of(forecast, trip.getBudget());
        boolean requiresConfirmation = state == BudgetState.ORANGE
                && trip.getBudgetConfirmedAt() == null;

        // Остаток = бюджет − факт (0.5); при полных данных совпадает с бюджетом − прогноз
        BigDecimal remaining = trip.getBudget().subtract(factTotal).setScale(2, RoundingMode.HALF_UP);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("plannedByCategory", plannedByCategoryKnown);
        details.put("unknownByCategory", unknownByCategory);
        details.put("factByCategory", factByCategory);
        details.put("plannedKnown", plannedKnown);
        details.put("factTotal", factTotal);
        details.put("forecast", forecast);
        details.put("knownArticles", knownArticles);
        details.put("unknownArticles", unknownArticles);
        details.put("knownShares", knownArticles + unknownArticles == 0
                ? "0 из 0 статей" : "Известно " + knownArticles + " из " + (knownArticles + unknownArticles) + " статей");
        details.put("state", state.name());
        details.put("warnings", buildWarnings(state, unknownArticles, trip));

        BigDecimal total = trip.getBudget().setScale(2, RoundingMode.HALF_UP);
        Optional<BudgetSnapshot> last = snapshotRepository.findFirstByTripIdOrderByIdDesc(tripId);
        BudgetSnapshot snapshot;
        if (!force && last.isPresent() && isSame(last.get(), total, forecast, remaining, jsonMapper.writeValueAsString(details))) {
            snapshot = last.get();
        } else {
            snapshot = new BudgetSnapshot();
            snapshot.setTripId(tripId);
            snapshot.setTotalBudget(total);
            snapshot.setPlannedExpenses(forecast);
            snapshot.setRemaining(remaining);
            snapshot.setCalculatedAt(LocalDateTime.now(ZoneOffset.UTC));
            snapshot.setDetails(jsonMapper.writeValueAsString(details));
            snapshot = snapshotRepository.save(snapshot);
        }

        trip.setBudgetState(state);
        tripRepository.save(trip);
        return new BudgetCalculation(snapshot, state, requiresConfirmation);
    }

    /** Обеспечивает совместимость с прежним вызовом. */
    @Transactional
    public BudgetSnapshot recalculateSnapshot(Long tripId, boolean force) {
        return recalculateDetailed(tripId, force).snapshot();
    }

    private List<String> buildWarnings(BudgetState state, int unknownArticles, Trip trip) {
        List<String> warnings = new ArrayList<>();
        if (unknownArticles > 0) {
            warnings.add("COST_UNKNOWN: нет суммы для " + unknownArticles + " статей, расчёт неполный");
        }
        switch (state) {
            case RED -> {
                warnings.add("BUDGET_EXCEEDED: расходы выше бюджета более чем на 10%");
                warnings.add("Маршрут сохраняется как черновик до подтверждения условий");
            }
            case ORANGE -> warnings.add("Превышение до 10%: требуется подтверждение владельца");
            case YELLOW -> warnings.add("Использовано больше 90% бюджета");
            case GREEN -> warnings.add("Резерв бюджета доступен");
        }
        warnings.add("Проживание и билеты до города не входят в расчёт (ФТ-070)");
        return warnings;
    }

    /**
     * Плановые статьи по категориям с учётом состава группы (ГТ-054, ГТ-055):
     * взрослая часть известна, детская — неизвестна без подтверждённой ставки.
     */
    private Map<String, CategoryTotal> calculatePlanned(Trip trip) {
        Map<String, CategoryTotal> result = new LinkedHashMap<>();
        for (BudgetCategory category : BudgetCategory.values()) {
            result.put(category.name(), new CategoryTotal(BigDecimal.ZERO.setScale(2), 0, 0));
        }
        BigDecimal adults = BigDecimal.valueOf(trip.getAdultsCount());
        int children = trip.getChildrenCount();

        for (RoutePoint point : routePointRepository.findByDayPlanTripIdOrderByOrder(trip.getId())) {
            // Плановая статья посещения: бесплатное посещение не добавляет статью (ГТ-055)
            if (point.getCostEstimate() != null && point.getCostEstimate().signum() > 0) {
                addArticle(result, categoryOf(point.getType()).name(), point.getCostEstimate(),
                        true, adults, children,
                        point.getCostSource() == null ? ru.shturmanai.entity.CostSource.ESTIMATE : point.getCostSource());
            }
            // Переезд от предыдущей точки считается даже у бесплатного посещения (ФТ-044, ФТ-067)
            if (point.getTransportCost() != null && point.getTransportCost().signum() > 0) {
                boolean perPerson = perPersonMode(point.getTransportMode());
                addArticle(result, BudgetCategory.TRANSPORT.name(), point.getTransportCost(),
                        perPerson, adults, children,
                        point.getTransportCostSource() == null ? ru.shturmanai.entity.CostSource.ESTIMATE : point.getTransportCostSource());
            }
        }
        return result;
    }

    private void addArticle(Map<String, CategoryTotal> result, String category, BigDecimal rate,
                            boolean perPerson, BigDecimal adults, int children,
                            ru.shturmanai.entity.CostSource source) {
        // Статья округляется один раз после умножения (ГТ-056)
        BigDecimal adultPart = rate.multiply(adults).setScale(2, RoundingMode.HALF_UP);
        if (perPerson && children > 0) {
            // Детская ставка не подтверждена: не заменяем взрослым тарифом (ФТ-066, ГТ-055)
            result.merge(category, new CategoryTotal(adultPart, 1, 1), CategoryTotal::plus);
        } else {
            BigDecimal perUnit = perPerson ? adultPart : rate.setScale(2, RoundingMode.HALF_UP);
            result.merge(category, new CategoryTotal(perUnit, 1, 0), CategoryTotal::plus);
        }
    }

    /** Общественный транспорт считается на человека, такси и машина — на группу (ФТ-067). */
    private boolean perPersonMode(TransportMode mode) {
        if (mode == null) return true;
        return switch (mode) {
            case TAXI, CAR -> false;
            default -> true;
        };
    }

    private BudgetCategory categoryOf(PointType type) {
        return switch (type) {
            case ATTRACTION, EVENT -> BudgetCategory.TICKETS;
            case FOOD -> BudgetCategory.FOOD;
            case TRANSPORT -> BudgetCategory.TRANSPORT;
            case WALK, SHOPPING, CUSTOM -> BudgetCategory.OTHER;
        };
    }

    private boolean isSame(BudgetSnapshot last, BigDecimal total, BigDecimal forecast,
                           BigDecimal remaining, String details) {
        return last.getTotalBudget().compareTo(total) == 0
                && last.getPlannedExpenses().compareTo(forecast) == 0
                && last.getRemaining().compareTo(remaining) == 0
                && details.equals(last.getDetails());
    }

    /** Итог категории: известная сумма и число статей. */
    public record CategoryTotal(BigDecimal known, int knownCount, int unknownCount) {

        CategoryTotal plus(CategoryTotal other) {
            return new CategoryTotal(known.add(other.known),
                    knownCount + other.knownCount, unknownCount + other.unknownCount);
        }
    }
}
