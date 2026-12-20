package ru.shturmanai.repository;

import ru.shturmanai.entity.PackingItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PackingItemRepository extends JpaRepository<PackingItem, Long> {

    List<PackingItem> findByTripIdOrderByCategoryAscIdAsc(Long tripId);

    Optional<PackingItem> findByIdAndTripId(Long id, Long tripId);

    @Modifying(flushAutomatically = true)
    @Query("delete from PackingItem p where p.tripId = :tripId")
    void deleteAllForTrip(@Param("tripId") Long tripId);

    long countByTripId(Long tripId);
}
