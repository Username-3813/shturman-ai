package ru.shturmanai.dto.request;

import jakarta.validation.constraints.NotNull;

public record UpdatePointFlagsRequest(@NotNull Long expectedRouteVersion, Boolean requiredPlace, Boolean visited) {}
