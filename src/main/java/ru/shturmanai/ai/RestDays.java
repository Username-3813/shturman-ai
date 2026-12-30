package ru.shturmanai.ai;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.type.TypeReference;
import java.time.LocalDate;
import java.util.*;

public final class RestDays {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private RestDays() {}

    public static List<LocalDate> normalize(List<LocalDate> dates) {
        if (dates==null) return List.of(); // старые снимки задач
        if (dates.size()>14 || dates.stream().anyMatch(Objects::isNull) || new HashSet<>(dates).size()!=dates.size())
            throw new IllegalArgumentException("Укажи уникальные даты отдыха (до 14)");
        return dates.stream().sorted().toList();
    }

    public static void validate(List<LocalDate> dates,LocalDate first,LocalDate last) {
        if (normalize(dates).stream().anyMatch(d -> d.isBefore(first) || d.isAfter(last)))
            throw new IllegalArgumentException("День отдыха вне дат поездки");
    }

    public static List<LocalDate> read(String json) {
        return json==null?List.of():normalize(JSON.readValue(json,new TypeReference<List<String>>() {})
                .stream().map(LocalDate::parse).toList());
    }

    public static String write(List<LocalDate> dates) {
        var normalized=normalize(dates);
        return normalized.isEmpty()?null:JSON.writeValueAsString(normalized.stream().map(LocalDate::toString).toList());
    }
}
