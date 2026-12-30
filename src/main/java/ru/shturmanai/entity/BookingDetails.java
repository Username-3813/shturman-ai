package ru.shturmanai.entity;

import tools.jackson.databind.json.JsonMapper;

/** Запись владельца, а не подтверждение или продажа со стороны поставщика. */
public record BookingDetails(Kind kind, Status status, Integer quantity, String provider, String reference, String note) {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public enum Kind { TICKET, RESERVATION }
    public enum Status { RESERVED, PURCHASED }

    public BookingDetails {
        if (kind == null || status == null || quantity == null || quantity < 1 || quantity > 20)
            throw new IllegalArgumentException("Укажи тип, статус и количество от 1 до 20");
        provider = clean(provider, 120);
        reference = clean(reference, 120);
        note = clean(note, 500);
    }

    private static String clean(String value, int limit) {
        if (value == null) return null;
        if (value.length() > limit || value.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Некорректный текст бронирования");
        return value.isBlank() ? null : value.strip();
    }

    public String toJson() { return JSON.writeValueAsString(this); }
    public static BookingDetails read(String value) { return value == null ? null : JSON.readValue(value, BookingDetails.class); }
}
