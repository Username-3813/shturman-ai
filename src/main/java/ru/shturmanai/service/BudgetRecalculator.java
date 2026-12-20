package ru.shturmanai.service;

import ru.shturmanai.entity.BudgetCategory;
import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.BudgetSnapshotRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class BudgetRecalculator {

    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");

    private final TripRepository tripRepository;
    private final RoutePointRepository routePointRepository;
    private final BudgetSnapshotRepository snapshotRepository;
    private final JsonMapper jsonMapper;

    public BudgetRecalculator(TripRepository tripRepository,
                            RoutePointRepository routePointRepository,
                            BudgetSnapshotRepository snapshotRepository,
                            JsonMapper jsonMapper) {
        this.tripRepository = tripRepository;
        this.routePointRepository = routePointRepository;
        this.snapshotRepository = snapshotRepository;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public BudgetSnapshot recalculate(Long tripId, boolean force) {
        Trip trip = tripRepository.findById(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        Map<String, BigDecimal> byCategory = calculateByCategory(trip);
        BigDecimal planned = byCategory.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add).min(MAX_AMOUNT).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = trip.getBudget().setScale(2, RoundingMode.HALF_UP);
        BigDecimal remaining = total.subtract(planned);
        String details = jsonMapper.writeValueAsString(byCategory);

        Optional<BudgetSnapshot> last = snapshotRepository.findFirstByTripIdOrderByIdDesc(tripId);
        if (!force && last.isPresent() && isSame(last.get(), total, planned, details)) return last.get();

        BudgetSnapshot snapshot = new BudgetSnapshot();
        snapshot.setTripId(tripId);
        snapshot.setTotalBudget(total);
        snapshot.setPlannedExpenses(planned);
        snapshot.setRemaining(remaining);
        snapshot.setCalculatedAt(LocalDateTime.now(ZoneOffset.UTC));
        snapshot.setDetails(details);
        return snapshotRepository.save(snapshot);
    }

    private Map<String, BigDecimal> calculateByCategory(Trip trip) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (BudgetCategory category : BudgetCategory.values())
            result.put(category.name(), BigDecimal.ZERO.setScale(2));
        BigDecimal people = BigDecimal.valueOf(trip.getPeopleCount());
        for (Object[] row : routePointRepository.sumCostByType(trip.getId())) {
            PointType type = (PointType) row[0];
            BigDecimal sum = (BigDecimal) row[1];
            BudgetCategory category = categoryOf(type);
            if (category != null) result.merge(category.name(), sum.multiply(people), BigDecimal::add);
        }
        // Стоимость переездов между точками (транспорт, предложенный нейросетью)
        BigDecimal transportSum = routePointRepository.sumTransportCost(trip.getId())
                .multiply(people);
        result.merge(BudgetCategory.TRANSPORT.name(), transportSum, BigDecimal::add);
        result.replaceAll((name, value) -> value.setScale(2, RoundingMode.HALF_UP).min(MAX_AMOUNT));
        return result;
    }

    private BudgetCategory categoryOf(PointType type) {
        return switch (type) {
            case ATTRACTION, EVENT -> BudgetCategory.TICKETS;
            case FOOD -> BudgetCategory.FOOD;
            case TRANSPORT -> BudgetCategory.TRANSPORT;
            case WALK, SHOPPING, CUSTOM -> BudgetCategory.OTHER;
        };
    }

    private boolean isSame(BudgetSnapshot last, BigDecimal total, BigDecimal planned, String details) {
        return last.getTotalBudget().compareTo(total) == 0
                && last.getPlannedExpenses().compareTo(planned) == 0
                && details.equals(last.getDetails());
    }
}
