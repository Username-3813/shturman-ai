package ru.shturmanai.integration.geocoding;

public interface GeocodingClient {

    /**
     * Геокодирует город: возвращает название, координаты центра и таймзону.
     * Город не найден: BusinessRuleException (422).
     * Сервис недоступен: ExternalServiceException (503).
     */
    GeocodeResult geocode(String city);

    /**
     * Геокодирует конкретный адрес (улица, дом, район, достопримечательность).
     * Возвращает координаты или null, если адрес не найден.
     * Не бросает исключений — возвращает null при ошибке.
     */
    GeocodeResult geocodeAddress(String address);
}