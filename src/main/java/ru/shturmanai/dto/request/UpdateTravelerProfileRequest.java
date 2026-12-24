package ru.shturmanai.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import ru.shturmanai.ai.TravelerPreferences;
import java.util.UUID;

/** Полная замена: null expectedRevision только при первом сохранении. */
public record UpdateTravelerProfileRequest(UUID expectedRevision,@NotNull Boolean consentToStore,
                                           @NotNull Boolean allowAi,@NotNull @Valid TravelerPreferences preferences) {}
