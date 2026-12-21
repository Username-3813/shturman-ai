package ru.shturmanai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Аварийный выключатель сервиса (ТЗ 5.0, 12.11 ServiceSwitch).
 * Аварийная блокировка действует немедленно: внешние вызовы отключённого
 * сервиса не выполняются до включения, значение кешируется не дольше 1 секунды.
 */
@Entity
@Table(name = "service_switches")
public class ServiceSwitch {

    public enum Service {
        AI("Нейросеть"),
        PLACES("Поиск мест 2ГИС"),
        GEOCODER("Геокодер 2ГИС"),
        WEATHER("Погода Open-Meteo"),
        GENERATION("Генерация маршрута"),
        EXPORT_PDF("Экспорт PDF"),
        REGISTRATION("Регистрация");

        private final String label;

        Service(String label) { this.label = label; }

        public String label() { return label; }
    }

    @Id
    @Enumerated(EnumType.STRING)
    @Column(length = 50)
    private Service service;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(nullable = false)
    private long version = 1;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(length = 500)
    private String reason;

    @PrePersist
    void onCreate() {
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Service getService() { return service; }
    public void setService(Service service) { this.service = service; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long updatedBy) { this.updatedBy = updatedBy; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
