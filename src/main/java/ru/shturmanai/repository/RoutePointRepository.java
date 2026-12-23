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

    @org.springframework.data.jpa.repository.Query("select p from RoutePoint p join DayPlan d on p.dayPlanId = d.id "
            + "where d.tripId = :tripId order by d.dayNumber asc, p.orderIndex asc")
    List<RoutePoint> findByDayPlanTripIdOrderByOrder(@org.springframework.data.repository.query.Param("tripId") Long tripId);

    @Query("""
            select distinct p.dgisId from RoutePoint p join DayPlan d on p.dayPlanId = d.id
              join Trip t on d.tripId = t.id
            where t.ownerId = :ownerId and p.visited = true and p.dgisId in :ids
            """)
    List<String> findVisitedIds(@Param("ownerId") Long ownerId, @Param("ids") Collection<String> ids);

    @Query("select distinct p.dgisId from RoutePoint p join DayPlan d on p.dayPlanId = d.id "
            + "where d.tripId = :tripId and p.dgisId in :ids")
    List<String> findExistingIds(@Param("tripId") Long tripId, @Param("ids") Collection<String> ids);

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