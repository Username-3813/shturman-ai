package ru.shturmanai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record ReplacePointRequest(
        @NotNull Long expectedRouteVersion,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_:@.-]{1,128}") String externalId,
        Boolean allowRevisit) {}
