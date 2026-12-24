package ru.shturmanai.entity;

import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Фактический расход поездки (ТЗ 5.0, раздел 0.5).
 * Владелец вводит, исправляет и удаляет расходы вручную или через чат;
 * перед записью из чата показывается сумма, категория и день.
 * Остаток = бюджет − факт; прогноз = факт + ещё не оплаченные плановые расходы.
 */
@Entity
@Table(name = "expenses")
public class Expense {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false, updatable = false)
    private Long tripId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "day_plan_id")
    private DayPlan day;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BudgetCategory category;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency = "RUB";

    @Column(length = 500)
    private String note;

    /** MANUAL — ручной ввод, CHAT — подтверждено из чата. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ExpenseSource source = ExpenseSource.MANUAL;

    @Column(name = "created_by", nullable = false, updatable = false)
    private Long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name="chat_expense_proposal_id",unique=true,updatable=false)
    private Long chatExpenseProposalId;

    public Long getChatExpenseProposalId() { return chatExpenseProposalId; }
    public void setChatExpenseProposalId(Long value) { chatExpenseProposalId=value; }

    @Column(name="route_point_id")
    private Long routePointId;
    @Enumerated(EnumType.STRING)
    @Column(name="article_kind",length=16)
    private BudgetArticleKind articleKind;
    @Column(name="settles_article",nullable=false)
    private boolean settlesArticle;

    public Long getRoutePointId() { return routePointId; }
    public void setRoutePointId(Long value) { routePointId=value; }
    public BudgetArticleKind getArticleKind() { return articleKind; }
    public void setArticleKind(BudgetArticleKind value) { articleKind=value; }
    public boolean isSettlesArticle() { return settlesArticle; }
    public void setSettlesArticle(boolean value) { settlesArticle=value; }

    /** Источник записи фактического расхода. */
    public enum ExpenseSource { MANUAL, CHAT }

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

    public Long getId() { return id; }
    public Long getTripId() { return tripId; }
    public void setTripId(Long tripId) { this.tripId = tripId; }
    public DayPlan getDay() { return day; }
    public void setDay(DayPlan day) { this.day = day; }
    public BudgetCategory getCategory() { return category; }
    public void setCategory(BudgetCategory category) { this.category = category; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public ExpenseSource getSource() { return source; }
    public void setSource(ExpenseSource source) { this.source = source; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
