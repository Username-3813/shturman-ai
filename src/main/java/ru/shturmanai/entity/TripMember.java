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
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Участник совместной поездки (ТЗ 5.0, раздел 0.7, 12.13).
 * Уникальна пара поездки и пользователя; владелец у поездки один
 * (частичный уникальный индекс для роли OWNER).
 */
@Entity
@Table(name = "trip_members", uniqueConstraints = {
        @UniqueConstraint(name = "uk_trip_members", columnNames = {"trip_id", "user_id"})
})
public class TripMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false, updatable = false)
    private Long tripId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TripMemberRole role = TripMemberRole.PARTICIPANT;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private Long createdBy;

    @PrePersist
    void onCreate() {
        this.createdAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    /** Owner is represented by trips.owner_id, not a mandatory trip_members row. */
    public static TripMember ownerView(Trip trip) {
        TripMember owner = new TripMember();
        owner.tripId = trip.getId();
        owner.userId = trip.getOwnerId();
        owner.role = TripMemberRole.OWNER;
        owner.createdAt = trip.getCreatedAt();
        owner.createdBy = trip.getOwnerId();
        return owner;
    }

    public Long getId() { return id; }
    public Long getTripId() { return tripId; }
    public void setTripId(Long tripId) { this.tripId = tripId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public TripMemberRole getRole() { return role; }
    public void setRole(TripMemberRole role) { this.role = role; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
}
