package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Фотографии точки маршрута, найденные через 2ГИС")
public record PointPhotosResponse(
        @Schema(description = "Идентификатор точки маршрута") Long pointId,
        @Schema(description = "URL фотографий (может быть пусто)") List<String> photos
) {
}
