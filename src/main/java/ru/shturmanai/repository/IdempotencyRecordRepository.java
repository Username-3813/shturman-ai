package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import ru.shturmanai.entity.IdempotencyRecord;

import java.util.Optional;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, Long> {

    Optional<IdempotencyRecord> findByUserIdAndEndpointAndIdempotencyKey(
            Long userId, String endpoint, String idempotencyKey);

    @Modifying
    @Query("delete from IdempotencyRecord r where r.userId = :userId and r.endpoint = :endpoint and r.idempotencyKey = :key and r.expiresAt <= :now")
    void deleteExpiredForKey(@Param("userId") Long userId, @Param("endpoint") String endpoint,
                             @Param("key") String key, @Param("now") LocalDateTime now);

    @Modifying
    @Query("delete from IdempotencyRecord r where r.expiresAt <= :now")
    void deleteAllExpired(@Param("now") LocalDateTime now);
}
