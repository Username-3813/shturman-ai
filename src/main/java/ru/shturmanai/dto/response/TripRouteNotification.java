package ru.shturmanai.dto.response;
import java.time.Instant;
import java.util.UUID;

public record TripRouteNotification(UUID eventId,Long tripId,String tripTitle,String kind,Instant changedAt,Instant readAt) {}
