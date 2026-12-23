package ru.shturmanai.dto.request;

import jakarta.validation.constraints.NotNull;

public record UpdatePointFlagsRequest(@NotNull Long expectedRouteVersion, Boolean requiredPlace, Boolean visited, Boolean pinned,
                                      ru.shturmanai.entity.PlaceExposure exposure) {
    public UpdatePointFlagsRequest(Long expectedRouteVersion, Boolean requiredPlace, Boolean visited, Boolean pinned) {
        this(expectedRouteVersion, requiredPlace, visited, pinned, null);
    }
    public UpdatePointFlagsRequest(Long expectedRouteVersion, Boolean requiredPlace, Boolean visited) {
        this(expectedRouteVersion, requiredPlace, visited, null);
    }
}
