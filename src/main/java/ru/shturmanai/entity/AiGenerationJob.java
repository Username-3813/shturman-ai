package ru.shturmanai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.ZoneOffset;

@Entity
@Table(name = "ai_generation_jobs")
public class AiGenerationJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false, updatable = false)
    private Long tripId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AiJobStatus status = AiJobStatus.PENDING;

    @Column(name = "request_payload", columnDefinition = "TEXT")
    private String requestPayload;

    @Column(name = "response_payload", columnDefinition = "TEXT")
    private String responsePayload;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(columnDefinition = "TEXT")
    private String warnings;

    /** Тип задачи: FULL или PARTIAL (ТЗ 12.12, 0.9). */
    @Enumerated(EnumType.STRING)
    @Column(name = "job_type", nullable = false, length = 20)
    private JobType jobType = JobType.FULL;

    /** Режим подбора мест: AI или SERVER_RULES (ГТ-065). */
    @Enumerated(EnumType.STRING)
    @Column(name = "selection_mode", length = 20)
    private SelectionMode selectionMode;

    /** Версия маршрута на момент запуска; при расхождении на применении — ROUTE_CHANGED (ГТ-039). */
    @Column(name = "expected_route_version")
    private Long expectedRouteVersion;

    @Column(name = "planner_profile_version")
    private Long plannerProfileVersion;

    public Long getPlannerProfileVersion() {return plannerProfileVersion;}
    public void setPlannerProfileVersion(Long version) {this.plannerProfileVersion=version;}

    /** Корреляционный идентификатор запроса (НФТ-038). */
    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    /** Резерв квоты результата до атомарного применения либо завершения без результата. */
    @Column(name = "reserved_quota_day")
    private LocalDate reservedQuotaDay;

    @Column(name = "reserved_quota_user_id")
    private Long reservedQuotaUserId;

    public LocalDate getReservedQuotaDay() { return reservedQuotaDay; }
    public void setReservedQuotaDay(LocalDate day) { this.reservedQuotaDay = day; }
    public Long getReservedQuotaUserId() { return reservedQuotaUserId; }
    public void setReservedQuotaUserId(Long userId) { this.reservedQuotaUserId = userId; }

    @Column(name="attempt_count",nullable=false)
    private int attemptCount;
    @Column(name="lease_expires_at")
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime leaseExpiresAt;
    @Column(name="next_attempt_at")
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime nextAttemptAt;

    public int getAttemptCount(){return attemptCount;}
    public void setAttemptCount(int value){attemptCount=value;}
    public LocalDateTime getLeaseExpiresAt(){return leaseExpiresAt;}
    public void setLeaseExpiresAt(LocalDateTime value){leaseExpiresAt=value;}
    public LocalDateTime getNextAttemptAt(){return nextAttemptAt;}
    public void setNextAttemptAt(LocalDateTime value){nextAttemptAt=value;}

    // PostgreSQL TIMESTAMP WITHOUT TIME ZONE хранит UTC без конвертации через часовой пояс JVM.
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTripId() {
        return tripId;
    }

    public void setTripId(Long tripId) {
        this.tripId = tripId;
    }

    public JobType getJobType() { return jobType; }
    public void setJobType(JobType jobType) { this.jobType = jobType; }
    public SelectionMode getSelectionMode() { return selectionMode; }
    public void setSelectionMode(SelectionMode selectionMode) { this.selectionMode = selectionMode; }
    public Long getExpectedRouteVersion() { return expectedRouteVersion; }
    public void setExpectedRouteVersion(Long expectedRouteVersion) { this.expectedRouteVersion = expectedRouteVersion; }
    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String correlationId) { this.correlationId = correlationId; }

    public AiJobStatus getStatus() {
        return status;
    }

    public void setStatus(AiJobStatus status) {
        this.status = status;
    }

    public String getRequestPayload() {
        return requestPayload;
    }

    public void setRequestPayload(String requestPayload) {
        this.requestPayload = requestPayload;
    }

    public String getResponsePayload() {
        return responsePayload;
    }

    public void setResponsePayload(String responsePayload) {
        this.responsePayload = responsePayload;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    
    public String getWarnings() {
        return warnings;
    }

    public void setWarnings(String warnings) {
        this.warnings = warnings;
    }
}