package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Параметры генерации чек-листа вещей")
public record GeneratePackingListRequest(
        @Schema(description = "Поездка с детьми — AI добавит детские вещи")
        Boolean withChildren
) {}
