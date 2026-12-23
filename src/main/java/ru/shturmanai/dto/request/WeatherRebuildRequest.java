package ru.shturmanai.dto.request;
import jakarta.validation.constraints.NotNull;

public record WeatherRebuildRequest(@NotNull Long expectedRouteVersion) {}
