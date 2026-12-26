package ru.shturmanai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Версионированная настройка приложения (ТЗ 5.0: «Настройки хранятся с версиями»,
 * 12.13 Plan/PolicyVersion). Каждая правка увеличивает версию и записывается
 * в app_settings_history.
 */
@Entity
@Table(name = "app_settings")
public class AppSetting {

    public enum ValueType { STRING, INT, DECIMAL, BOOL }

    @Id
    @Column(length = 100)
    private String key;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String value;

    @Enumerated(EnumType.STRING)
    @Column(name = "value_type", nullable = false, length = 10)
    private ValueType valueType = ValueType.STRING;

    @Column(nullable = false)
    private long version = 1;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(length = 500)
    private String reason;

    @jakarta.persistence.PrePersist
    @PreUpdate
    void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
    public ValueType getValueType() { return valueType; }
    public void setValueType(ValueType valueType) { this.valueType = valueType; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
