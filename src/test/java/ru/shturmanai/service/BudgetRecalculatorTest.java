package ru.shturmanai.service;

import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.repository.BudgetSnapshotRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BudgetRecalculatorTest {

    @Mock private TripRepository tripRepository;
    @Mock private RoutePointRepository routePointRepository;
    @Mock private BudgetSnapshotRepository snapshotRepository;
    @Mock private JsonMapper jsonMapper;

    @InjectMocks private BudgetRecalculator recalculator;

    private Trip trip;

    @BeforeEach
    void setUp() {
        trip = new Trip();
        trip.setId(1L);
        trip.setBudget(new BigDecimal("10000.00"));
        trip.setPeopleCount(2);
        lenient().when(jsonMapper.writeValueAsString(any())).thenReturn("{}");
    }

    @Test
    @DisplayName("TRANSPORT-точки считаются в бюджете")
    void transportPointsNowCounted() {
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        when(routePointRepository.sumCostByType(1L)).thenReturn(Arrays.<Object[]>asList(
                new Object[]{PointType.TRANSPORT, new BigDecimal("5000.00")}
        ));
        when(routePointRepository.sumTransportCost(1L)).thenReturn(BigDecimal.ZERO);
        when(snapshotRepository.findFirstByTripIdOrderByIdDesc(1L)).thenReturn(Optional.empty());
        when(snapshotRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BudgetSnapshot snapshot = recalculator.recalculate(1L, false);
        assertThat(snapshot.getPlannedExpenses()).isEqualByComparingTo(new BigDecimal("10000.00"));
        assertThat(snapshot.getRemaining()).isEqualByComparingTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("суммирует по категориям с учётом peopleCount")
    void calculatesTotal() {
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        when(routePointRepository.sumCostByType(1L)).thenReturn(Arrays.<Object[]>asList(
                new Object[]{PointType.ATTRACTION, new BigDecimal("500.00")},
                new Object[]{PointType.FOOD, new BigDecimal("800.00")},
                new Object[]{PointType.TRANSPORT, new BigDecimal("200.00")}
        ));
        when(routePointRepository.sumTransportCost(1L)).thenReturn(BigDecimal.ZERO);
        when(snapshotRepository.findFirstByTripIdOrderByIdDesc(1L)).thenReturn(Optional.empty());
        when(snapshotRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BudgetSnapshot snapshot = recalculator.recalculate(1L, false);
        // TICKETS 1000 + FOOD 1600 + TRANSPORT 400 = 3000
        assertThat(snapshot.getPlannedExpenses()).isEqualByComparingTo(new BigDecimal("3000.00"));
        assertThat(snapshot.getRemaining()).isEqualByComparingTo(new BigDecimal("7000.00"));
    }

    @Test
    @DisplayName("переезды между точками идут в категорию TRANSPORT")
    void transportLegsCounted() {
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        when(routePointRepository.sumCostByType(1L)).thenReturn(List.of());
        // Переезды: 3 рейса по 60 ₽ на человека = 180 × 2 человека = 360
        when(routePointRepository.sumTransportCost(1L)).thenReturn(new BigDecimal("180.00"));
        when(snapshotRepository.findFirstByTripIdOrderByIdDesc(1L)).thenReturn(Optional.empty());
        when(snapshotRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BudgetSnapshot snapshot = recalculator.recalculate(1L, false);
        assertThat(snapshot.getPlannedExpenses()).isEqualByComparingTo(new BigDecimal("360.00"));
        assertThat(snapshot.getRemaining()).isEqualByComparingTo(new BigDecimal("9640.00"));
    }
}
