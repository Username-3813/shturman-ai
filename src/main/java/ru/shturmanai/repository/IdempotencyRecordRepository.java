package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.shturmanai.entity.IdempotencyRecord;

import java.util.Optional;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, Long> {

    Optional<IdempotencyRecord> findByUserIdAndEndpointAndIdempotencyKey(
            Long userId, String endpoint, String idempotencyKey);

    void deleteByExpiresAtBefore(java.time.LocalDateTime threshold);

    long countByExpiresAtBefore(java.time.LocalDateTime threshold);
}
