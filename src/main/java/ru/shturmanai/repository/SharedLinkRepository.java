package ru.shturmanai.repository;

import ru.shturmanai.entity.SharedLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SharedLinkRepository extends JpaRepository<SharedLink, Long> {

    Optional<SharedLink> findByToken(String token);

    Optional<SharedLink> findByIdAndTripId(Long id, Long tripId);
}