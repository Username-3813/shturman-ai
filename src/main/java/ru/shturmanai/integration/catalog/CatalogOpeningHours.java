package ru.shturmanai.integration.catalog;

import tools.jackson.databind.JsonNode;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Данные Places API items.schedule / items.schedule_special.
 * null означает отсутствие достоверных часов, пустой список — закрытый день.
 * Минуты могут превышать 1440 у интервала, переходящего через полночь.
 */
public record CatalogOpeningHours(Map<DayOfWeek, List<Interval>> weekly,
                                  Map<LocalDate, List<Interval>> special,
                                  LocalDate validFrom, LocalDate validTo) {
    public record Interval(int start, int end) {
        public Interval {
            if (start < 0 || start >= 1440 || end <= start || end > 2880)
                throw new IllegalArgumentException("Invalid interval");
        }
    }

    public CatalogOpeningHours {
        weekly = weekly == null ? null : Map.copyOf(weekly);
        special = Map.copyOf(special);
    }

    /** Неизвестный/неподдержанный формат не трактуется как круглосуточное открытие. */
    public static CatalogOpeningHours parse(JsonNode schedule, JsonNode exceptions) {
        try {
            Map<DayOfWeek, List<Interval>> week = null;
            LocalDate from = null, to = null;
            if (schedule != null && schedule.isObject() && !schedule.isEmpty()) {
                week = new EnumMap<>(DayOfWeek.class);
                from = dateOrNull(schedule.path("date_from"));
                to = dateOrNull(schedule.path("date_to"));
                if (from != null && to != null && from.isAfter(to)) return null;
                boolean allDay = schedule.path("is_24x7").asBoolean(false);
                for (DayOfWeek day : DayOfWeek.values()) {
                    String key = day.name().substring(0, 1) + day.name().substring(1, 3).toLowerCase(Locale.ROOT);
                    var hours = schedule.path(key);
                    if (allDay) week.put(day, List.of(new Interval(0, 1440)));
                    else if (!hours.isMissingNode()) week.put(day, intervals(hours.path("working_hours")));
                }
                if (week.isEmpty()) week = null;
            }
            Map<LocalDate, List<Interval>> special = new HashMap<>();
            if (exceptions != null && !exceptions.isMissingNode() && !exceptions.isNull()) {
                if (!exceptions.isArray() || exceptions.size() > 366) return null;
                for (JsonNode node : exceptions) {
                    LocalDate date = LocalDate.parse(node.path("date").asString(""));
                    if (special.putIfAbsent(date, intervals(node.path("working_hours"))) != null) return null;
                }
            }
            if (week == null && special.isEmpty()) return null;
            return new CatalogOpeningHours(week, special, from, to);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static LocalDate dateOrNull(JsonNode node) {
        if (node.isMissingNode() || node.isNull() || node.asString("").isBlank()) return null;
        return LocalDate.parse(node.asString());
    }

    private static List<Interval> intervals(JsonNode hours) {
        if (!hours.isArray() || hours.size() > 24) throw new IllegalArgumentException("Invalid working_hours");
        List<Interval> result = new ArrayList<>();
        for (JsonNode node : hours) {
            // Пара явных null не задаёт доступный интервал (не считаем открытым).
            if (node.path("from").isNull() && node.path("to").isNull()) continue;
            int start = minutes(node.path("from").asString(""));
            int end = minutes(node.path("to").asString(""));
            // Равные границы не доказывают круглосуточное открытие. Для него есть is_24x7.
            if (start == end || start == 1440) throw new IllegalArgumentException("Ambiguous interval");
            if (end < start) end += 1440;
            result.add(new Interval(start, end));
        }
        return List.copyOf(result);
    }

    private static int minutes(String value) {
        if ("24:00".equals(value)) return 1440;
        var time = LocalTime.parse(value);
        if (time.getSecond() != 0 || time.getNano() != 0) throw new IllegalArgumentException("Not minute precision");
        return time.toSecondOfDay() / 60;
    }

    private List<Interval> source(LocalDate date) {
        if (special.containsKey(date)) return special.get(date);
        if (weekly == null || (validFrom != null && date.isBefore(validFrom))
                || (validTo != null && date.isAfter(validTo))) return null;
        return weekly.getOrDefault(date.getDayOfWeek(), List.of());
    }

    /** Исключение на дату целиком заменяет обычное расписание, включая ночной остаток. */
    public List<Interval> day(LocalDate date) {
        List<Interval> today = source(date);
        if (today == null) return null;
        List<Interval> windows = new ArrayList<>();
        for (Interval interval : today) windows.add(new Interval(interval.start(), Math.min(1440, interval.end())));
        if (!special.containsKey(date)) {
            List<Interval> yesterday = source(date.minusDays(1));
            if (yesterday != null) for (Interval interval : yesterday) {
                if (interval.end() > 1440) windows.add(new Interval(0, interval.end() - 1440));
            }
        }
        windows.sort(Comparator.comparingInt(Interval::start));
        List<Interval> merged = new ArrayList<>();
        for (Interval interval : windows) {
            if (!merged.isEmpty() && merged.getLast().end() >= interval.start()) {
                Interval previous = merged.removeLast();
                merged.add(new Interval(previous.start(), Math.max(previous.end(), interval.end())));
            } else merged.add(interval);
        }
        return List.copyOf(merged);
    }

    public static boolean known(CatalogOpeningHours hours, LocalDate date) {
        return hours != null && hours.day(date) != null;
    }

    /** -1, если весь визит не помещается в доступное окно. */
    public static int earliest(CatalogOpeningHours hours, LocalDate date, int start, int duration, int limit) {
        List<Interval> windows = hours == null ? null : hours.day(date);
        if (windows == null) return start + duration <= limit ? start : -1;
        for (Interval interval : windows) {
            int candidate = Math.max(start, interval.start());
            if (candidate + duration <= Math.min(limit, interval.end())) return candidate;
        }
        return -1;
    }
}
