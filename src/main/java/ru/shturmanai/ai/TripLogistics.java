package ru.shturmanai.ai;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Только введённые владельцем координаты. Не подтверждённые места каталога. */
public record TripLogistics(Endpoint arrival, Endpoint departure, List<Stay> stays) {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public static final TripLogistics EMPTY = new TripLogistics(null, null, List.of());

    public TripLogistics {
        stays = stays == null ? List.of() : List.copyOf(stays);
        if (stays.size() > 14) throw new IllegalArgumentException("Не более 14 ночёвок");
    }

    public record Position(BigDecimal latitude, BigDecimal longitude, String label) {
        public Position {
            if (latitude == null || longitude == null || latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0
                    || longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0
                    || latitude.scale() > 8 || longitude.scale() > 8
                    || (label != null && label.length() > 255))
                throw new IllegalArgumentException("Некорректные координаты или название пункта");
        }
        Position withoutLabel() { return new Position(latitude, longitude, null); }
    }

    public record Endpoint(Position position, int reserveMinutes) {
        public Endpoint {
            if (position == null || reserveMinutes < 0 || reserveMinutes > 360)
                throw new IllegalArgumentException("Укажи пункт и запас от 0 до 360 минут");
        }
        Endpoint withoutLabel() { return new Endpoint(position.withoutLabel(), reserveMinutes); }
    }

    /** nightFrom включительно, nightUntil исключительно; дата ночёвки — день её начала. */
    public record Stay(LocalDate nightFrom, LocalDate nightUntil, Position position,
                       boolean startNextMorning, boolean returnInEvening) {
        public Stay {
            if (nightFrom == null || nightUntil == null || !nightFrom.isBefore(nightUntil) || position == null)
                throw new IllegalArgumentException("Некорректный диапазон ночёвок");
        }
        boolean includes(LocalDate night) { return !night.isBefore(nightFrom) && night.isBefore(nightUntil); }
        Stay withoutLabel() { return new Stay(nightFrom, nightUntil, position.withoutLabel(), startNextMorning, returnInEvening); }
    }

    public void validateDates(LocalDate first, LocalDate last) {
        var nights = new java.util.HashSet<LocalDate>();
        for (Stay stay : stays) {
            if (stay.nightFrom().isBefore(first) || stay.nightUntil().isAfter(last))
                throw new IllegalArgumentException("Ночёвки должны находиться между датами поездки");
            for (var night = stay.nightFrom(); night.isBefore(stay.nightUntil()); night = night.plusDays(1))
                if (!nights.add(night)) throw new IllegalArgumentException("Ночёвки не должны пересекаться");
        }
    }

    public Position origin(LocalDate day, LocalDate first) {
        if (day.equals(first) && arrival != null) return arrival.position();
        return stays.stream().filter(s -> s.startNextMorning() && s.includes(day.minusDays(1)))
                .map(Stay::position).findFirst().orElse(null);
    }

    public Position destination(LocalDate day, LocalDate last) {
        if (day.equals(last) && departure != null) return departure.position();
        return stays.stream().filter(s -> s.returnInEvening() && s.includes(day))
                .map(Stay::position).findFirst().orElse(null);
    }

    /** Адреса и пользовательские названия не нужны рабочему снимку планировщика. */
    public TripLogistics withoutLabels() {
        return new TripLogistics(arrival == null ? null : arrival.withoutLabel(),
                departure == null ? null : departure.withoutLabel(), stays.stream().map(Stay::withoutLabel).toList());
    }

    public static TripLogistics read(String json) {
        return json == null ? null : JSON.readValue(json, TripLogistics.class);
    }
    public String toJson() { return JSON.writeValueAsString(this); }
}
