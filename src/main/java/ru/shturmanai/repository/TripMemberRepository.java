package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.shturmanai.entity.TripMember;
import ru.shturmanai.entity.TripMemberRole;

import java.util.List;
import java.util.Optional;

public interface TripMemberRepository extends JpaRepository<TripMember, Long> {

    List<TripMember> findByTripIdOrderByCreatedAtAsc(Long tripId);

    Optional<TripMember> findByTripIdAndUserId(Long tripId, Long userId);

    boolean existsByTripIdAndUserId(Long tripId, Long userId);

    long countByTripId(Long tripId);

    long countByTripIdAndRole(Long tripId, TripMemberRole role);

    boolean existsByTripIdAndUserIdAndRole(Long tripId, Long userId, TripMemberRole role);

    List<TripMember> findByUserId(Long userId);

    void deleteByTripIdAndUserId(Long tripId, Long userId);
}
