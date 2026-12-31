package ru.shturmanai.repository;

import ru.shturmanai.entity.DayPlan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DayPlanRepository extends JpaRepository<DayPlan, Long> {

    List<DayPlan> findByTripIdOrderByDayNumber(Long tripId);

    Optional<DayPlan> findByIdAndTripId(Long id, Long tripId);

    boolean existsByTripIdAndDate(Long tripId, LocalDate date);

    boolean existsByTripId(Long tripId);

    @Query("select count(p) > 0 from RoutePoint p join DayPlan d on p.dayPlanId = d.id where d.tripId = :tripId and (p.visitBooking is not null or p.legBooking is not null)")
    boolean hasPointBookings(@Param("tripId") Long tripId);

    @Query("select count(p) > 0 from RoutePoint p join DayPlan d on p.dayPlanId = d.id where d.tripId = :tripId and p.legBooking is not null")
    boolean hasTransportBookings(@Param("tripId") Long tripId);

    @Query("select count(p) > 0 from RoutePoint p join DayPlan d on p.dayPlanId = d.id where d.tripId = :tripId and p.fixedTime = true")
    boolean hasFixedTimes(@Param("tripId") Long tripId);

    @Modifying(flushAutomatically = true)
    @Query("delete from DayPlan d where d.tripId = :tripId")
    void deleteAllForTrip(@Param("tripId") Long tripId);

    @Modifying(flushAutomatically = true)
    @Query("delete from DayPlan d where d.tripId = :tripId and d.id not in :keepIds")
    void deleteAllForTripExcept(@Param("tripId") Long tripId,@Param("keepIds") java.util.Collection<Long> keepIds);
}