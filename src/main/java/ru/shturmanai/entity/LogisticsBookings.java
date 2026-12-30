package ru.shturmanai.entity;

import ru.shturmanai.ai.TripLogistics;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.type.TypeReference;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Приватные брони для уже заданной логистики. Не входят в снимок задачи ИИ. */
public final class LogisticsBookings {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private LogisticsBookings() {}

    public enum Scope { ARRIVAL, DEPARTURE, STAY }

    public record Target(Scope scope, LocalDate nightFrom) {
        public Target {
            if (scope == null || (scope == Scope.STAY) != (nightFrom != null))
                throw new IllegalArgumentException("Дату начала ночёвки указывают только для STAY");
        }

        public void validate(TripLogistics logistics, LocalTime arrival, LocalTime departure) {
            if (logistics == null || switch (scope) {
                case ARRIVAL -> logistics.arrival() == null || arrival == null;
                case DEPARTURE -> logistics.departure() == null || departure == null;
                case STAY -> logistics.stays().stream().noneMatch(s -> nightFrom.equals(s.nightFrom()));
            }) throw new IllegalArgumentException("Сначала задай соответствующий пункт или ночёвку в логистике");
        }
    }

    public record Entry(Target target, BookingDetails booking) {
        public Entry {
            Objects.requireNonNull(target);
            Objects.requireNonNull(booking);
        }
    }

    public static List<Entry> read(String value) {
        return value == null ? List.of() : List.copyOf(JSON.readValue(value, new TypeReference<List<Entry>>() {}));
    }

    public static String update(String current, Target target, BookingDetails value) {
        var entries = new ArrayList<>(read(current));
        entries.removeIf(e -> e.target().equals(target));
        if (value != null) entries.add(new Entry(target, value));
        return entries.isEmpty() ? null : JSON.writeValueAsString(entries);
    }

    public static boolean sameSchedule(Trip trip, LocalTime arrival, LocalTime departure, TripLogistics configuration) {
        return Objects.equals(trip.getArrivalTime(), arrival) && Objects.equals(trip.getDepartureTime(), departure)
                && Objects.equals(withoutLabels(TripLogistics.read(trip.getLogistics())), withoutLabels(configuration));
    }

    private static TripLogistics withoutLabels(TripLogistics value) { return value == null ? null : value.withoutLabels(); }
}
