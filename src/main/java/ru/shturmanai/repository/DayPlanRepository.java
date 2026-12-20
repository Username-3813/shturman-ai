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

    @Modifying(flushAutomatically = true)
    @Query("delete from DayPlan d where d.tripId = :tripId")
    void deleteAllForTrip(@Param("tripId") Long tripId);
}