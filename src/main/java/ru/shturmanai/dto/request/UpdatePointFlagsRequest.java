package ru.shturmanai.dto.request;

import jakarta.validation.constraints.NotNull;

public record UpdatePointFlagsRequest(@NotNull Long expectedRouteVersion, Boolean requiredPlace, Boolean visited, Boolean pinned) {
    public UpdatePointFlagsRequest(Long expectedRouteVersion, Boolean requiredPlace, Boolean visited) {
        this(expectedRouteVersion, requiredPlace, visited, null);
    }
}
