package ru.shturmanai.dto.request;

import jakarta.validation.constraints.*;
import ru.shturmanai.ai.TravelerPreferences.Category;
import java.util.List;

public record PublishRouteRequest(@NotNull @PositiveOrZero Long expectedRouteVersion,
        @NotBlank @Size(max=120) String title,
        @NotBlank @Size(max=1000) String description,
        @Size(max=8) List<@NotNull Category> categories,
        Boolean familySuitable,@AssertTrue Boolean consentToPublish) {}
