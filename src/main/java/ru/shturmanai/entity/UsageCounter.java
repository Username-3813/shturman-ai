package ru.shturmanai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * Счётчик расходных операций (ТЗ 5.0, 12.11 НФТ-061, НФТ-046).
 * Составной ключ (scope, subject_id, period_type, period_start, metric).
 * Периоды считаются по UTC; суточный период начинается в 00:00 UTC.
 */
@Entity
@Table(name = "usage_counters")
@IdClass(UsageCounter.Pk.class)
public class UsageCounter {

    public enum Scope { USER, TRIP }

    public enum PeriodType { MINUTE, DAY, MONTH }

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 20)
    private Scope scope;

    @Id
    @Column(name = "subject_id", nullable = false)
    private Long subjectId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 10)
    private PeriodType periodType;

    @Id
    @Column(name = "period_start", nullable = false)
    private LocalDate periodStart;

    @Id
    @Column(name = "metric", nullable = false, length = 40)
    private String metric;

    @Column(nullable = false)
    private int value;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public UsageCounter() {
    }

    public UsageCounter(Scope scope, Long subjectId, PeriodType periodType,
                        LocalDate periodStart, String metric, int value) {
        this.scope = scope;
        this.subjectId = subjectId;
        this.periodType = periodType;
        this.periodStart = periodStart;
        this.metric = metric;
        this.value = value;
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    /** Составной ключ по первым четырём полям и метрике (ТЗ 12.11). */
    public static class Pk implements Serializable {
        private Scope scope;
        private Long subjectId;
        private PeriodType periodType;
        private LocalDate periodStart;
        private String metric;

        public Pk() {
        }

        public Pk(Scope scope, Long subjectId, PeriodType periodType, LocalDate periodStart, String metric) {
            this.scope = scope;
            this.subjectId = subjectId;
            this.periodType = periodType;
            this.periodStart = periodStart;
            this.metric = metric;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Pk pk)) return false;
            return scope == pk.scope && Objects.equals(subjectId, pk.subjectId)
                    && periodType == pk.periodType && Objects.equals(periodStart, pk.periodStart)
                    && Objects.equals(metric, pk.metric);
        }

        @Override
        public int hashCode() {
            return Objects.hash(scope, subjectId, periodType, periodStart, metric);
        }
    }

    public Scope getScope() { return scope; }
    public Long getSubjectId() { return subjectId; }
    public PeriodType getPeriodType() { return periodType; }
    public LocalDate getPeriodStart() { return periodStart; }
    public String getMetric() { return metric; }
    public int getValue() { return value; }
    public void setValue(int value) {
        this.value = value;
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }
}
