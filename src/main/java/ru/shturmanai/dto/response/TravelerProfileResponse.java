package ru.shturmanai.dto.response;

import ru.shturmanai.ai.TravelerPreferences;
import java.time.Instant;
import java.util.UUID;

public record TravelerProfileResponse(boolean saved,UUID revision,boolean allowAi,String consentVersion,
                                      Instant consentedAt,Instant aiConsentedAt,Instant updatedAt,
                                      TravelerPreferences preferences) {
    public static TravelerProfileResponse empty() {
        return new TravelerProfileResponse(false,null,false,null,null,null,null,null);
    }
}
