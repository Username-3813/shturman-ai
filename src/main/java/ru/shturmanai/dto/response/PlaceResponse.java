package ru.shturmanai.dto.response;

import ru.shturmanai.integration.catalog.CatalogPlace;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Место из поиска 2ГИС")
public record PlaceResponse(
        @Schema(description = "Идентификатор объекта в 2ГИС") String id,
        @Schema(description = "Название места") String name,
        @Schema(description = "Адрес") String address,
        @Schema(description = "Широта") BigDecimal latitude,
        @Schema(description = "Долгота") BigDecimal longitude,
        @Schema(description = "Рейтинг 0..5 (может быть null)") BigDecimal rating,
        @Schema(description = "Число отзывов (может быть null)") Integer reviewsCount,
        @Schema(description = "Рубрики 2ГИС") List<String> rubrics,
        @Schema(description = "URL фотографий места") List<String> photos,
        @Schema(description = "Тип объекта 2ГИС: branch, building, poi, sight, ...") String type
) {
    public static PlaceResponse from(CatalogPlace place) {
        return new PlaceResponse(
                place.externalId(),
                place.name(),
                place.address(),
                place.latitude(),
                place.longitude(),
                place.rating(),
                place.reviewsCount(),
                place.rubrics(),
                place.photos(),
                place.type());
    }
}
