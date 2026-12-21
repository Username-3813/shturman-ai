package ru.shturmanai.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AiGenerationJobRepository extends JpaRepository<AiGenerationJob, Long> {
    boolean existsByTripIdAndStatusIn(Long tripId, Collection<AiJobStatus> statuses);
    Optional<AiGenerationJob> findFirstByTripIdAndStatusInOrderByIdDesc(Long tripId, Collection<AiJobStatus> statuses);
    long countByStatus(AiJobStatus status);

    interface JobRef {
        Long getId();
        Long getTripId();
    }

    Optional<JobRef> findFirstByStatusOrderByCreatedAtAscIdAsc(AiJobStatus status);
    List<JobRef> findByStatusAndCreatedAtLessThanEqual(AiJobStatus status, LocalDateTime threshold);
    List<JobRef> findByStatusAndStartedAtLessThanEqual(AiJobStatus status, LocalDateTime threshold);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from AiGenerationJob j where j.id = :id")
    Optional<AiGenerationJob> findByIdForUpdate(@Param("id") Long id);

    @Query("select j.tripId from AiGenerationJob j where j.id = :id")
    Optional<Long> findTripId(@Param("id") Long id);
}
