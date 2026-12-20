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

    long countByOwnerIdAndStatusIn(Long ownerId, java.util.Set<ru.shturmanai.entity.TripStatus> statuses);


    Page<Trip> findByOwnerId(Long ownerId, Pageable pageable);

    java.util.List<Trip> findByOwnerId(Long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select t from Trip t where t.id = :id")
Optional<Trip> findByIdForUpdate(@Param("id") Long id);
}