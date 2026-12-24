package ru.shturmanai.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Явное согласие владельца на изменение только указанных дней текущей версии. */
public record PartialRebuildRequest(@NotNull Long expectedRouteVersion,
                                    @NotNull @Size(min = 1, max = 14) List<@NotNull @Positive Long> dayIds,
                                    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                                    Boolean useTravelerProfile) {
    public PartialRebuildRequest(Long expectedRouteVersion,List<Long> dayIds) {
        this(expectedRouteVersion,dayIds,null);
    }
}
