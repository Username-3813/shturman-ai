package ru.shturmanai.repository;

import ru.shturmanai.entity.RoutePoint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RoutePointRepository extends JpaRepository<RoutePoint, Long> {

    List<RoutePoint> findByDayPlanIdOrderByOrderIndex(Long dayPlanId);

    List<RoutePoint> findByDayPlanIdInOrderByOrderIndex(Collection<Long> dayPlanIds);

    Optional<RoutePoint> findByIdAndDayPlanId(Long id, Long dayPlanId);

    @Query("select coalesce(max(p.orderIndex), 0) from RoutePoint p where p.dayPlanId = :dayPlanId")
    int findMaxOrderIndex(@Param("dayPlanId") Long dayPlanId);

    @Query("select p.type, coalesce(sum(p.costEstimate), 0) from RoutePoint p "
        + "where p.dayPlanId in (select d.id from DayPlan d where d.tripId = :tripId) group by p.type")
    List<Object[]> sumCostByType(@Param("tripId") Long tripId);

    @Query("select coalesce(sum(p.transportCost), 0) from RoutePoint p "
        + "where p.dayPlanId in (select d.id from DayPlan d where d.tripId = :tripId)")
    BigDecimal sumTransportCost(@Param("tripId") Long tripId);
}