package ru.shturmanai.repository;

import ru.shturmanai.entity.Trip;

import jakarta.persistence.LockModeType;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TripRepository extends JpaRepository<Trip, Long> {

    @Query(value="SELECT id FROM users WHERE id=:ownerId FOR NO KEY UPDATE",nativeQuery=true)
    Long lockOwnerForCreation(@Param("ownerId") Long ownerId);

    long countByOwnerIdAndStatusIn(Long ownerId, java.util.Set<ru.shturmanai.entity.TripStatus> statuses);


    @Query("""
            SELECT t FROM Trip t WHERE t.ownerId=:userId OR EXISTS
                (SELECT 1 FROM TripMember m WHERE m.tripId=t.id AND m.userId=:userId AND m.role=ru.shturmanai.entity.TripMemberRole.PARTICIPANT)
            """)
    Page<Trip> findVisibleByUserId(@Param("userId") Long userId, Pageable pageable);

    Page<Trip> findByOwnerId(Long ownerId, Pageable pageable);

    java.util.List<Trip> findByOwnerId(Long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select t from Trip t where t.id = :id")
Optional<Trip> findByIdForUpdate(@Param("id") Long id);
}