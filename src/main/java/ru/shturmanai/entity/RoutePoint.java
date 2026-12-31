package ru.shturmanai.entity;

import ru.shturmanai.ai.TransportMode;

import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Entity;
import jakarta.persistence.Embedded;
import jakarta.persistence.AttributeOverride;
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
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "route_points")
public class RoutePoint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "day_plan_id", nullable = false)
    private Long dayPlanId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PointType type;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(length = 500)
    private String address;

    @Column(precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(precision = 9, scale = 6)
    private BigDecimal longitude;

    @Column(name = "dgis_id", length = 128)
    private String dgisId;

    @Column(name = "catalog_verified_at")
    private LocalDateTime catalogVerifiedAt;

    public String getDgisId() { return dgisId; }
    public void setDgisId(String dgisId) { this.dgisId = dgisId; }
    public LocalDateTime getCatalogVerifiedAt() { return catalogVerifiedAt; }
    public void setCatalogVerifiedAt(LocalDateTime value) { this.catalogVerifiedAt = value; }

    @Column(name = "required_place", nullable = false)
    private boolean requiredPlace;
    @Column(name = "visited", nullable = false)
    private boolean visited;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PlaceExposure exposure = PlaceExposure.UNKNOWN;

    public PlaceExposure getExposure() { return exposure; }
    public void setExposure(PlaceExposure value) { exposure = value == null ? PlaceExposure.UNKNOWN : value; }

    @Column(nullable = false)
    private boolean pinned;
    @Column(name = "manual_transport", nullable = false)
    private boolean manualTransport;

    @Column(name = "fixed_time", nullable = false)
    private boolean fixedTime;

    @Column(name = "opening_windows", columnDefinition = "TEXT")
    private String openingWindows;

    @Column(name="opening_hours_verified_at")
    @JdbcTypeCode(SqlTypes.LOCAL_DATE_TIME)
    private LocalDateTime openingHoursVerifiedAt;

    public String openingWindows() { return openingWindows; }
    public void setOpeningWindows(String value) {
        openingWindows=value;
        openingHoursVerifiedAt=value==null?null:catalogVerifiedAt;
    }
    public LocalDateTime getOpeningHoursVerifiedAt() {return openingHoursVerifiedAt;}
    public void setOpeningHoursVerifiedAt(LocalDateTime value) {openingHoursVerifiedAt=value;}

    public boolean isFixedTime() { return fixedTime; }
    public void setFixedTime(boolean value) { fixedTime = value; }

    public boolean isPinned() { return pinned; }
    public void setPinned(boolean value) { pinned = value; }
    public boolean isManualTransport() { return manualTransport; }
    public void setManualTransport(boolean value) { manualTransport = value; }

    @Column(name = "visit_booking", columnDefinition = "TEXT")
    private String visitBooking;
    @Column(name = "leg_booking", columnDefinition = "TEXT")
    private String legBooking;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public BookingDetails booking(BudgetArticleKind article) {
        return BookingDetails.read(article == BudgetArticleKind.VISIT ? visitBooking : legBooking);
    }

    public void setBooking(BudgetArticleKind article, BookingDetails booking) {
        String value = booking == null ? null : booking.toJson();
        if (article == BudgetArticleKind.VISIT) visitBooking = value;
        else legBooking = value;
    }

    public boolean hasBooking() { return visitBooking != null || legBooking != null; }
    public boolean hasVisitBooking() { return visitBooking != null; }
    public boolean hasTransportBooking() { return legBooking != null; }

    @Column(name = "opening_hours_checked", nullable = false)
    private boolean openingHoursChecked;

    public boolean isRequiredPlace() { return requiredPlace; }
    public void setRequiredPlace(boolean value) { requiredPlace = value; }
    public boolean isVisited() { return visited; }
    public void setVisited(boolean value) { visited = value; }
    public boolean isOpeningHoursChecked() { return openingHoursChecked; }
    public void setOpeningHoursChecked(boolean value) { openingHoursChecked = value; }

    @JdbcTypeCode(SqlTypes.LOCAL_TIME)
    @Column(name = "start_time")
    private LocalTime startTime;

    @JdbcTypeCode(SqlTypes.LOCAL_TIME)
    @Column(name = "end_time")
    private LocalTime endTime;

    @Column(name = "duration_minutes")
    private Integer durationMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "transport_mode", length = 20)
    private TransportMode transportMode;

    @Column(name = "transport_minutes")
    private Integer transportMinutes;

    @Column(name = "transport_cost", precision = 12, scale = 2)
    private BigDecimal transportCost;

    @Column(name = "transport_note", length = 255)
    private String transportNote;

    @Column(name = "cost_estimate", precision = 12, scale = 2)
    private BigDecimal costEstimate;

    /** Источник стоимости посещения (8.2, ФТ-048, КА-025). */
    @Enumerated(EnumType.STRING)
    @Column(name = "cost_source", nullable = false, length = 20)
    private CostSource costSource = CostSource.ESTIMATE;

    /** Валюта стоимости посещения (ФТ-007: хранится с явным кодом валюты). */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency = "RUB";

    /** Источник стоимости переезда (ФТ-048: TARIFF, ESTIMATE или MANUAL). */
    @Enumerated(EnumType.STRING)
    @Column(name = "transport_cost_source", length = 20)
    private CostSource transportCostSource;

    @Embedded
    @AttributeOverride(name="quality",column=@Column(name="visit_price_quality",nullable=false,length=16))
    @AttributeOverride(name="unit",column=@Column(name="visit_price_unit",nullable=false,length=16))
    @AttributeOverride(name="childRate",column=@Column(name="visit_child_rate",precision=12,scale=2))
    @AttributeOverride(name="reference",column=@Column(name="visit_price_reference",length=500))
    @AttributeOverride(name="checkedOn",column=@Column(name="visit_price_checked_on"))
    @AttributeOverride(name="ageRatesJson",column=@Column(name="visit_age_rates",columnDefinition="TEXT"))
    private PriceTerms visitPrice=PriceTerms.unknown();

    @Embedded
    @AttributeOverride(name="quality",column=@Column(name="leg_price_quality",nullable=false,length=16))
    @AttributeOverride(name="unit",column=@Column(name="leg_price_unit",nullable=false,length=16))
    @AttributeOverride(name="childRate",column=@Column(name="leg_child_rate",precision=12,scale=2))
    @AttributeOverride(name="reference",column=@Column(name="leg_price_reference",length=500))
    @AttributeOverride(name="checkedOn",column=@Column(name="leg_price_checked_on"))
    @AttributeOverride(name="ageRatesJson",column=@Column(name="leg_age_rates",columnDefinition="TEXT"))
    private PriceTerms legPrice=PriceTerms.unknown();

    @Column(name = "order_index", nullable = false)
    private int orderIndex;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PointSource source = PointSource.USER;

    @Column(precision = 3, scale = 2)
    private BigDecimal confidence;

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

    public Long getDayPlanId() {
        return dayPlanId;
    }

    public void setDayPlanId(Long dayPlanId) {
        this.dayPlanId = dayPlanId;
    }

    public PointType getType() {
        return type;
    }

    public void setType(PointType type) {
        this.type = type;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public BigDecimal getLatitude() {
        return latitude;
    }

    public void setLatitude(BigDecimal latitude) {
        this.latitude = latitude;
    }

    public BigDecimal getLongitude() {
        return longitude;
    }

    public void setLongitude(BigDecimal longitude) {
        this.longitude = longitude;
    }

    public LocalTime getStartTime() {
        return startTime;
    }

    public void setStartTime(LocalTime startTime) {
        this.startTime = startTime;
    }

    public LocalTime getEndTime() {
        return endTime;
    }

    public void setEndTime(LocalTime endTime) {
        this.endTime = endTime;
    }

    public Integer getDurationMinutes() {
        return durationMinutes;
    }

    public void setDurationMinutes(Integer durationMinutes) {
        this.durationMinutes = durationMinutes;
    }

    public TransportMode getTransportMode() {
        return transportMode;
    }

    public void setTransportMode(TransportMode transportMode) {
        this.transportMode = transportMode;
    }

    public Integer getTransportMinutes() {
        return transportMinutes;
    }

    public void setTransportMinutes(Integer transportMinutes) {
        this.transportMinutes = transportMinutes;
    }

    public BigDecimal getTransportCost() {
        return transportCost;
    }

    public void setTransportCost(BigDecimal transportCost) {
        this.transportCost = transportCost;
        this.legPrice=transportCost==null?PriceTerms.unknown():PriceTerms.approximate(PriceTerms.transportUnit(transportMode));
        if (transportCost==null) this.transportCostSource=null;
        else if (this.transportCostSource==null) this.transportCostSource=CostSource.ESTIMATE;
    }

    public String getTransportNote() {
        return transportNote;
    }

    public void setTransportNote(String transportNote) {
        this.transportNote = transportNote;
    }

    public BigDecimal getCostEstimate() {
        return costEstimate;
    }

    public void setCostEstimate(BigDecimal costEstimate) {
        this.costEstimate = costEstimate;
        this.visitPrice=costEstimate==null?PriceTerms.unknown():PriceTerms.approximate(PriceTerms.Unit.PER_PERSON);
        if (costEstimate==null) this.costSource=CostSource.ESTIMATE;
    }

    public PriceTerms getVisitPrice() { return visitPrice; }
    public void setVisitPrice(PriceTerms terms) { this.visitPrice=terms; }
    public PriceTerms getLegPrice() { return legPrice; }
    public void setLegPrice(PriceTerms terms) { this.legPrice=terms; }

    public CostSource getCostSource() { return costSource; }
    public void setCostSource(CostSource costSource) { this.costSource = costSource; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public CostSource getTransportCostSource() { return transportCostSource; }
    public void setTransportCostSource(CostSource transportCostSource) { this.transportCostSource = transportCostSource; }

    public int getOrderIndex() {
        return orderIndex;
    }

    public void setOrderIndex(int orderIndex) {
        this.orderIndex = orderIndex;
    }

    public PointSource getSource() {
        return source;
    }

    public void setSource(PointSource source) {
        this.source = source;
    }

    public BigDecimal getConfidence() {
        return confidence;
    }

    public void setConfidence(BigDecimal confidence) {
        this.confidence = confidence;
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