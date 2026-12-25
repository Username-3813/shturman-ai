package ru.shturmanai.dto.request;

import jakarta.validation.constraints.NotNull;
import ru.shturmanai.ai.GroupTravelInterests.Selection;
import java.util.UUID;

/** Только свои явно опубликованные для текущей поездки предпочтения. */
public record UpdateGroupInterestsRequest(UUID expectedRevision,@NotNull Selection selection) {}
