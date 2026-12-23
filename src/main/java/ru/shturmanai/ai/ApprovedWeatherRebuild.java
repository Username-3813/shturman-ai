package ru.shturmanai.ai;

import ru.shturmanai.integration.catalog.CatalogPlace;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Только серверный снимок из подтверждённого предложения. Не принимается из тела запроса клиента. */
public record ApprovedWeatherRebuild(UUID previewId, Instant expiresAt, List<Replacement> replacements) {
    public ApprovedWeatherRebuild { replacements = List.copyOf(replacements); }

    public record Replacement(Long dayId, Long pointId, String previousDgisId,
                              CatalogPlace place, LocalTime start, LocalTime end) {}
}
