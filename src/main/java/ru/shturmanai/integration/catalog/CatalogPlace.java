package ru.shturmanai.integration.catalog;

import java.math.BigDecimal;
import java.util.List;

/**
 * Место из поиска 2ГИС (Places API /3.0/items).
 *
 * @param externalId   идентификатор объекта в 2ГИС
 * @param name         название места
 * @param address      адрес (address_name)
 * @param latitude     широта
 * @param longitude    долгота
 * @param rating       рейтинг 0..5 (может отсутствовать)
 * @param reviewsCount число отзывов (может отсутствовать)
 * @param rubrics      названия рубрик («Музеи», «Кафе и рестораны», ...)
 * @param photos       URL фотографий места
 * @param type         тип объекта 2ГИС: branch, building, poi, sight, ...
 */
public record CatalogPlace(
        String externalId,
        String name,
        String address,
        BigDecimal latitude,
        BigDecimal longitude,
        BigDecimal rating,
        Integer reviewsCount,
        List<String> rubrics,
        List<String> photos,
        String type,
        CatalogOpeningHours openingHours) {
    public CatalogPlace(String externalId, String name, String address, BigDecimal latitude,
                        BigDecimal longitude, BigDecimal rating, Integer reviewsCount,
                        List<String> rubrics, List<String> photos, String type) {
        this(externalId, name, address, latitude, longitude, rating, reviewsCount, rubrics, photos, type, null);
    }
}
