package ru.shturmanai.ai;

import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import tools.jackson.databind.json.JsonMapper;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** Только окна конкретного дня, известные при получении снимка каталога. Не актуализация. */
public record OpeningWindowSnapshot(String date, List<CatalogOpeningHours.Interval> intervals) {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    public static final int FRESH_HOURS=24;

    /** Display-only status, never a new provider check. */
    public static String status(ru.shturmanai.entity.RoutePoint point,java.time.LocalDateTime now) {
        try {
            if(point.openingWindows()==null || point.getOpeningHoursVerifiedAt()==null
                    || point.getStartTime()==null || point.getEndTime()==null) return "OPENING_HOURS_UNKNOWN";
            var snapshot=JSON.readValue(point.openingWindows(),OpeningWindowSnapshot.class);
            if(!point.getOpeningHoursVerifiedAt().plusHours(FRESH_HOURS).isAfter(now)) return "DATA_STALE";
            return snapshot.fits(point.getStartTime(),point.getEndTime())?"VERIFIED":"WORKING_HOURS_MISMATCH";
        } catch(RuntimeException e){return "OPENING_HOURS_UNKNOWN";}
    }

    public static String capture(CatalogOpeningHours hours, LocalDate date) {
        var windows=hours==null?null:hours.day(date);
        return windows==null?null:JSON.writeValueAsString(new OpeningWindowSnapshot(date.toString(),windows));
    }

    public static OpeningWindowSnapshot read(String raw,LocalDate date) {
        if(raw==null) return null;
        var snapshot=JSON.readValue(raw,OpeningWindowSnapshot.class);
        return date.toString().equals(snapshot.date())?snapshot:null;
    }

    public boolean fits(LocalTime start,LocalTime end) {
        int a=DailyAgenda.minute(start),b=DailyAgenda.minute(end);
        return intervals.stream().anyMatch(i -> i.start()<=a && i.end()>=b);
    }
}
