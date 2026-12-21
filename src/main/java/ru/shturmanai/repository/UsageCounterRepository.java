package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.shturmanai.entity.UsageCounter;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Доступ к счётчикам расходных операций (ТЗ 12.11). Атомарное потребление
 * выполняется нативным UPDATE с условием лимита (QuotaCounterRepositoryImpl),
 * поэтому конкурентные запросы не списывают больше остатка (КА-034, КА-038).
 */
public interface UsageCounterRepository extends JpaRepository<UsageCounter, UsageCounter.Pk> {

    Optional<UsageCounter> findByScopeAndSubjectIdAndPeriodTypeAndPeriodStartAndMetric(
            UsageCounter.Scope scope, Long subjectId, UsageCounter.PeriodType periodType,
            LocalDate periodStart, String metric);

    List<UsageCounter> findByScopeAndSubjectIdAndPeriodStart(
            UsageCounter.Scope scope, Long subjectId, LocalDate periodStart);

    /**
     * Атомарно увеличивает счётчик, если остаток позволяет. Возвращает число
     * затронутых строк: 1 — резерв создан, 0 — квота исчерпана.
     */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = """
            INSERT INTO usage_counters (scope, subject_id, period_type, period_start, metric, value, updated_at)
            VALUES (:scope, :subjectId, :periodType, :periodStart, :metric, :amount, NOW())
            ON CONFLICT (scope, subject_id, period_type, period_start, metric)
            DO UPDATE SET value = usage_counters.value + :amount, updated_at = NOW()
            WHERE usage_counters.value + :amount <= :limit
            """, nativeQuery = true)
    int tryConsumeNative(@org.springframework.data.repository.query.Param("scope") String scope,
                         @org.springframework.data.repository.query.Param("subjectId") Long subjectId,
                         @org.springframework.data.repository.query.Param("periodType") String periodType,
                         @org.springframework.data.repository.query.Param("periodStart") LocalDate periodStart,
                         @org.springframework.data.repository.query.Param("metric") String metric,
                         @org.springframework.data.repository.query.Param("amount") int amount,
                         @org.springframework.data.repository.query.Param("limit") int limit);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = """
            UPDATE usage_counters SET value = value - 1, updated_at = NOW()
            WHERE scope = 'USER' AND subject_id = :userId AND period_type = 'DAY'
              AND period_start = :day AND metric = 'FULL_GENERATION' AND value > 0
            """, nativeQuery = true)
    int releaseFullGeneration(@org.springframework.data.repository.query.Param("userId") Long userId,
                              @org.springframework.data.repository.query.Param("day") LocalDate day);

    @org.springframework.data.jpa.repository.Query(value = """
            SELECT COUNT(*)::int FROM ai_generation_jobs WHERE reserved_quota_user_id=:userId AND reserved_quota_day=:day
            AND status IN ('PENDING','RUNNING')
            """, nativeQuery = true)
    int countGenerationReservations(@org.springframework.data.repository.query.Param("userId") Long userId,
                                    @org.springframework.data.repository.query.Param("day") LocalDate day);

    /** Текущее значение счётчика (0, если записи нет). */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT COALESCE((SELECT value FROM usage_counters
            WHERE scope = :scope AND subject_id = :subjectId AND period_type = :periodType
              AND period_start = :periodStart AND metric = :metric), 0)
            """, nativeQuery = true)
    int valueOf(@org.springframework.data.repository.query.Param("scope") String scope,
                @org.springframework.data.repository.query.Param("subjectId") Long subjectId,
                @org.springframework.data.repository.query.Param("periodType") String periodType,
                @org.springframework.data.repository.query.Param("periodStart") LocalDate periodStart,
                @org.springframework.data.repository.query.Param("metric") String metric);
}
