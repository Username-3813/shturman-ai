package ru.shturmanai.dto.response;

import ru.shturmanai.ai.GroupTravelInterests.*;
import java.time.Instant;
import java.util.UUID;

public record GroupInterestsResponse(Long tripId,boolean canEditOwn,Hints group,OwnSelection own) {
    public record OwnSelection(UUID revision,Selection selection,Instant updatedAt) {}
}
