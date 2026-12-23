package ru.shturmanai.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Только чтение состояния и отметка уведомления; не изменяет маршрут. */
public record WeatherMonitorResponse(Long tripId, Long routeVersion, boolean monitoringEnabled,
                                     String state, Instant lastAttemptAt, Instant nextCheckAt,
                                     Instant lastCheckedAt, Notification notification) {
    public record InboxItem(Long tripId, String tripTitle, Long routeVersion, Notification notification) {}
    public record Notification(UUID id, Instant createdAt, Instant observedAt, Instant readAt,
                               boolean stale, List<WeatherRebuildPreviewResponse.Risk> risks) {}
}
