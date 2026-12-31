package ru.shturmanai.entity;

import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import ru.shturmanai.ai.Pace;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "trips")
public class Trip {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private Long ownerId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String city;

    @Column(name = "city_latitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal cityLatitude;

    @Column(name = "city_longitude", nullable = false, precision = 9, scale = 6)
    private BigDecimal cityLongitude;

    @Column(name = "city_timezone", nullable = false, length = 64)
    private String cityTimezone;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @JdbcTypeCode(SqlTypes.LOCAL_TIME)
    @Column(name = "arrival_time")
    private LocalTime arrivalTime;

    @JdbcTypeCode(SqlTypes.LOCAL_TIME)
    @Column(name = "departure_time")
    private LocalTime departureTime;

    @Column(columnDefinition = "TEXT")
    private String logistics;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getLogistics() { return logistics; }
    public void setLogistics(String logistics) { this.logistics = logistics; }

    @Column(name = "daily_planning", columnDefinition = "TEXT")
    private String dailyPlanning;
    @Column(name = "daily_agenda", columnDefinition = "TEXT")
    private String dailyAgenda;

    @Column(name = "search_hints", columnDefinition = "TEXT")
    private String searchHints;

    public String searchHints() { return searchHints; }
    public void setSearchHints(String value) { searchHints=value; }

    @Column(name = "rest_days", columnDefinition = "TEXT")
    private String restDays;

    public List<LocalDate> restDays() { return ru.shturmanai.ai.RestDays.read(restDays); }
    public boolean isRestDay(LocalDate date) { return date != null && restDays().contains(date); }
    public void setRestDays(List<LocalDate> dates) { restDays = ru.shturmanai.ai.RestDays.write(dates); }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getDailyPlanning() { return dailyPlanning; }
    public void setDailyPlanning(String value) { dailyPlanning=value; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getDailyAgenda() { return dailyAgenda; }
    public void setDailyAgenda(String value) { dailyAgenda=value; }

    @Column(name = "logistics_bookings", columnDefinition = "TEXT")
    private String logisticsBookings;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getLogisticsBookings() { return logisticsBookings; }
    public void setLogisticsBookings(String value) { logisticsBookings = value; }
    public boolean hasLogisticsBookings() { return logisticsBookings != null; }

    @Column(name = "max_daily_walking_km", nullable = false)
    private int maxDailyWalkingKm = 10;
    public int getMaxDailyWalkingKm() { return maxDailyWalkingKm; }
    public void setMaxDailyWalkingKm(int value) { maxDailyWalkingKm = value; }

    public LocalTime getArrivalTime() { return arrivalTime; }
    public void setArrivalTime(LocalTime value) { this.arrivalTime = value; }
    public LocalTime getDepartureTime() { return departureTime; }
    public void setDepartureTime(LocalTime value) { this.departureTime = value; }

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal budget;

    @Column(name = "people_count", nullable = false)
    private int peopleCount = 1;

    // ===== Параметры ТЗ 5.0 (раздел 12.2) =====

    /** Количество взрослых (ФТ-065, ГТ-054). */
    @Column(name = "adults_count", nullable = false)
    private int adultsCount = 1;

    /** Количество детей (ФТ-065, ГТ-054). */
    @Column(name = "children_count", nullable = false)
    private int childrenCount = 0;

    /** Код валюты, MVP — RUB (ФТ-007). */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency = "RUB";

    /** Режим темпа: SLOW, MODERATE, INTENSE, INDIVIDUAL (0.4, ГТ-050). */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Pace pace = Pace.MODERATE;

    /** Предпочтительный транспорт (ФТ-011): WALK, PUBLIC_TRANSPORT, TAXI, CARSHARING или сочетание. */
    @Column(name = "transport_preference", length = 20)
    private String transportPreference;

    /** Настройки индивидуального темпа (0.4): JSON PacePolicy.IndividualSettings. */
    @Column(name = "pace_settings", columnDefinition = "TEXT")
    private String paceSettings;

    /** Состояние бюджета по порогам 0.5: GREEN, YELLOW, ORANGE, RED. */
    @Enumerated(EnumType.STRING)
    @Column(name = "budget_state", length = 20)
    private BudgetState budgetState;

    /** Момент подтверждения владельцем превышения в диапазоне ORANGE (0.5, V5-05). */
    @Column(name = "budget_confirmed_at")
    private LocalDateTime budgetConfirmedAt;

    @Column(name="budget_confirmed_signature",length=64)
    private String budgetConfirmedSignature;

    public String getBudgetConfirmedSignature() { return budgetConfirmedSignature; }
    public void setBudgetConfirmedSignature(String signature) { budgetConfirmedSignature=signature; }

    /** Пересчитывает peopleCount из состава группы (взрослые + дети). */
    public void normalizeGroup() {
        if (adultsCount < 1) adultsCount = 1;
        if (childrenCount < 0) childrenCount = 0;
        this.peopleCount = adultsCount + childrenCount;
    }

    /** Фиксирует правку маршрута: увеличивает общую версию в той же транзакции (ГТ-038). */
    public void touchRoute() {
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public int getAdultsCount() { return adultsCount; }
    public void setAdultsCount(int adultsCount) { this.adultsCount = adultsCount; }
    public int getChildrenCount() { return childrenCount; }
    public void setChildrenCount(int childrenCount) { this.childrenCount = childrenCount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public Pace getPace() { return pace; }
    public void setPace(Pace pace) { this.pace = pace; }
    public String getTransportPreference() { return transportPreference; }
    public void setTransportPreference(String transportPreference) { this.transportPreference = transportPreference; }
    public String getPaceSettings() { return paceSettings; }
    public void setPaceSettings(String paceSettings) { this.paceSettings = paceSettings; }
    public BudgetState getBudgetState() { return budgetState; }
    public void setBudgetState(BudgetState budgetState) { this.budgetState = budgetState; }
    public LocalDateTime getBudgetConfirmedAt() { return budgetConfirmedAt; }
    public void setBudgetConfirmedAt(LocalDateTime budgetConfirmedAt) { this.budgetConfirmedAt = budgetConfirmedAt; }

    @Convert(converter = StringListConverter.class)
    @Column(columnDefinition = "TEXT")
    private List<String> interests = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TripStatus status = TripStatus.DRAFT;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Version
    private Long version;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public BigDecimal getCityLatitude() {
        return cityLatitude;
    }

    public void setCityLatitude(BigDecimal cityLatitude) {
        this.cityLatitude = cityLatitude;
    }

    public BigDecimal getCityLongitude() {
        return cityLongitude;
    }

    public void setCityLongitude(BigDecimal cityLongitude) {
        this.cityLongitude = cityLongitude;
    }

    public String getCityTimezone() {
        return cityTimezone;
    }

    public void setCityTimezone(String cityTimezone) {
        this.cityTimezone = cityTimezone;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public void setStartDate(LocalDate startDate) {
        this.startDate = startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public void setEndDate(LocalDate endDate) {
        this.endDate = endDate;
    }

    public BigDecimal getBudget() {
        return budget;
    }

    public void setBudget(BigDecimal budget) {
        this.budget = budget;
    }

    public int getPeopleCount() {
        return peopleCount;
    }

    public void setPeopleCount(int peopleCount) {
        this.peopleCount = peopleCount;
    }

    public List<String> getInterests() {
        return interests;
    }

    public void setInterests(List<String> interests) {
        this.interests = interests;
    }

    public TripStatus getStatus() {
        return status;
    }

    public void setStatus(TripStatus status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}