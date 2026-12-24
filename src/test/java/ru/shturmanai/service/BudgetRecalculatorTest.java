package ru.shturmanai.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.entity.BudgetCategory;
import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.BudgetState;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.Expense;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.repository.BudgetSnapshotRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.ExpenseRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Правила бюджета ТЗ 5.0 (0.5, ГТ-054…056): состав группы, неизвестные
 * детские ставки, пороги 90/100/110% без округления, факт и прогноз.
 */
@ExtendWith(MockitoExtension.class)
class BudgetRecalculatorTest {

    @Mock private TripRepository tripRepository;
    @Mock private RoutePointRepository routePointRepository;
    @Mock private DayPlanRepository dayPlanRepository;
    @Mock private ExpenseRepository expenseRepository;
    @Mock private BudgetSnapshotRepository snapshotRepository;
    @Mock private BudgetLimitsStore limits;

    private Trip trip;
    private BudgetRecalculator recalculator;
    private JsonMapper jsonMapper;

    @BeforeEach
    void setUp() throws Exception {
        jsonMapper = JsonMapper.builder().build();
        recalculator = new BudgetRecalculator(tripRepository, routePointRepository,
                dayPlanRepository, expenseRepository, snapshotRepository, jsonMapper, limits);
        trip = new Trip();
        trip.setId(1L);
        trip.setBudget(new BigDecimal("10000.00"));
        trip.setPeopleCount(2);
        trip.setAdultsCount(2);
        trip.setChildrenCount(0);
        trip.setCurrency("RUB");
        lenient().when(limits.find(1L)).thenReturn(java.util.Map.of());
        lenient().when(expenseRepository.findByTripIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        lenient().when(snapshotRepository.findFirstByTripIdOrderByIdDesc(1L)).thenReturn(Optional.empty());
        lenient().when(snapshotRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(tripRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(trip));
        lenient().when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L)).thenReturn(List.of());
    }

    private RoutePoint point(PointType type, String costPerPerson) {
        RoutePoint point = new RoutePoint();
        point.setType(type);
        point.setCostEstimate(new BigDecimal(costPerPerson));
        return point;
    }

    private RoutePoint leg(TransportMode mode, String costPerUnit) {
        RoutePoint point = new RoutePoint();
        point.setType(PointType.ATTRACTION);
        point.setCostEstimate(BigDecimal.ZERO);
        point.setTransportMode(mode);
        point.setTransportCost(new BigDecimal(costPerUnit));
        return point;
    }

    @Test
    @DisplayName("2 взрослых по 500: TICKETS = 1000 (статья PER_PERSON, ГТ-056)")
    void calculatesAdultsOnly() {
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L))
                .thenReturn(List.of(point(PointType.ATTRACTION, "500.00")));

        BudgetSnapshot snapshot = recalculator.recalculate(1L, false);
        assertThat(snapshot.getPlannedExpenses()).isEqualByComparingTo("1000.00");
        // Остаток = бюджет − факт (0.5): факт пока 0
        assertThat(snapshot.getRemaining()).isEqualByComparingTo("10000.00");
        assertThat(trip.getBudgetState()).isEqualTo(BudgetState.GREEN);
    }

    @Test
    @DisplayName("дети без подтверждённой ставки: детская часть неизвестна (ФТ-066, ГТ-055)")
    void childrenWithoutRateAreUnknown() {
        trip.setAdultsCount(2);
        trip.setChildrenCount(1);
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L))
                .thenReturn(List.of(point(PointType.ATTRACTION, "500.00")));

        BudgetRecalculator.BudgetCalculation calc = recalculator.recalculateDetailed(1L, false);
        // Взрослая часть: 2 × 500 = 1000; детская часть неизвестна → COST_UNKNOWN
        assertThat(calc.snapshot().getPlannedExpenses()).isEqualByComparingTo("1000.00");
        assertThat(calc.snapshot().getDetails()).contains("COST_UNKNOWN");
        assertThat(calc.snapshot().getDetails()).contains("Известно 1 из 2 статей");
    }

    @Test
    @DisplayName("переезд на группу (такси) считается один раз, автобус — на человека (ФТ-067)")
    void transportGroupVsPerson() {
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L)).thenReturn(List.of(
                leg(TransportMode.TAXI, "400.00"),
                leg(TransportMode.BUS, "60.00")
        ));

        BudgetSnapshot snapshot = recalculator.recalculate(1L, false);
        // Такси: 400 на группу; автобус: 60 × 2 = 120 → транспорт 520
        assertThat(snapshot.getPlannedExpenses()).isEqualByComparingTo("520.00");
    }

    @Test
    @DisplayName("пороги 0.5: 90%, 100%, 110% и плюс копейка без округления процентов")
    void thresholdStates() {
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L))
                .thenReturn(List.of(point(PointType.ATTRACTION, "500.00")));
        // План 1000 (2 × 500). Границы 0.5 против бюджета 10000: 90% = 9000, 100% = 10000, 110% = 11000
        assertThat(stateWithFact("8000.00")).isEqualTo(BudgetState.GREEN);
        assertThat(stateWithFact("8000.01")).isEqualTo(BudgetState.YELLOW);
        assertThat(stateWithFact("9000.00")).isEqualTo(BudgetState.YELLOW);
        assertThat(stateWithFact("9000.01")).isEqualTo(BudgetState.ORANGE);
        assertThat(stateWithFact("10000.00")).isEqualTo(BudgetState.ORANGE);
        assertThat(stateWithFact("10000.01")).isEqualTo(BudgetState.RED);
    }

    @Test
    @DisplayName("бюджет 0 и положительная сумма → RED без деления (ТЗ 0.5)")
    void zeroBudget() {
        trip.setBudget(new BigDecimal("0.00"));
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L))
                .thenReturn(List.of(point(PointType.ATTRACTION, "100.00")));
        assertThat(recalculator.recalculateDetailed(1L, false).state()).isEqualTo(BudgetState.RED);
    }

    @Test
    @DisplayName("расход без связи учитывается отдельно от плана (0.5)")
    void factAndForecast() {
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L))
                .thenReturn(List.of(point(PointType.ATTRACTION, "500.00")));
        when(expenseRepository.findByTripIdOrderByCreatedAtDesc(1L))
                .thenReturn(List.of(expense(BudgetCategory.TICKETS, "500.00")));

        BudgetSnapshot snapshot = recalculator.recalculate(1L, false);
        // Факт 500, план 1000 (расход не привязан к плановой статье) → прогноз 1500, остаток 9500
        assertThat(snapshot.getPlannedExpenses()).isEqualByComparingTo("1500.00");
        assertThat(snapshot.getRemaining()).isEqualByComparingTo("9500.00");
    }

    /** Считает состояние при заданном факте (переопределяя заглушку расходов). */
    private BudgetState stateWithFact(String fact) {
        org.mockito.Mockito.reset(expenseRepository);
        when(expenseRepository.findByTripIdOrderByCreatedAtDesc(1L))
                .thenReturn(List.of(expense(BudgetCategory.FOOD, fact)));
        return recalculator.recalculateDetailed(1L, true).state();
    }

    private Expense expense(BudgetCategory category, String amount) {
        Expense expense = new Expense();
        expense.setTripId(1L);
        expense.setCategory(category);
        expense.setAmount(new BigDecimal(amount));
        expense.setCreatedBy(7L);
        return expense;
    }

    @Test
    void countsFreeUnknownAndPaidVisitsSeparately() {
        RoutePoint missing = point(PointType.ATTRACTION, "0");
        missing.setCostEstimate(null);
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L)).thenReturn(List.of(
                missing, point(PointType.ATTRACTION, "0"), point(PointType.ATTRACTION, "120")));
        BudgetSnapshot result = recalculator.recalculate(1L, false);
        assertThat(result.getPlannedExpenses()).isEqualByComparingTo("240");
        assertThat(result.getDetails()).contains("Известно 2 из 3 статей", "COST_UNKNOWN")
                .doesNotContain("Резерв бюджета доступен");
    }

    @Test
    void missingFareCountsOnlyWhenLegExists() {
        RoutePoint second = leg(TransportMode.TAXI, "0");
        second.setTransportCost(null);
        when(routePointRepository.findByDayPlanTripIdOrderByOrder(1L))
                .thenReturn(List.of(point(PointType.ATTRACTION, "0"), second));
        assertThat(recalculator.recalculate(1L, false).getDetails())
                .contains("Известно 2 из 3 статей", "COST_UNKNOWN");
    }
}
