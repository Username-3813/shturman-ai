package ru.shturmanai.repository;

import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AiGenerationJobRepository extends JpaRepository<AiGenerationJob, Long> {

    boolean existsByTripIdAndStatusIn(Long tripId, Collection<AiJobStatus> statuses);

    Optional<AiGenerationJob> findFirstByTripIdAndStatusInOrderByIdDesc(Long tripId, Collection<AiJobStatus> statuses);

    long countByStatus(AiJobStatus status);

    List<AiGenerationJob> findByStatusInAndCreatedAtBefore(Collection<AiJobStatus> statuses, LocalDateTime threshold);
}