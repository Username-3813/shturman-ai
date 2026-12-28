package ru.shturmanai.export;

import ru.shturmanai.ai.TransportLabels;
import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.PriceTerms;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Сборка iCalendar (.ics, RFC 5545) из маршрута поездки.
 *
 * На каждый день создаётся событие «на весь день» (DTSTART;VALUE=DATE) со списком
 * всех точек в описании, а для точек с указанным временем — отдельные события
 * DTSTART/DTEND, переведённые в UTC из таймзоны города поездки.
 *
 * Формат: CRLF-переводы строк, экранирование по RFC 5545, fold длинных строк
 * по 75 октетов, GEO и LOCATION у событий с координатами. Названия транспорта
 * пишутся по-русски («Дорога: пешком, 15 мин»), а не кодами enum.
 */
@Component
public class IcsCalendarBuilder {

    private static final DateTimeFormatter UTC_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final int MAX_OCTETS = 75;
    private static final String UID_SUFFIX = "@shturman-ai";

    public String build(Trip trip, List<DayPlan> days, Map<Long, List<RoutePoint>> pointsByDay, Instant now) {
        ZoneId zone = resolveZone(trip);
        StringBuilder out = new StringBuilder();
        append(out, "BEGIN:VCALENDAR");
        append(out, "VERSION:2.0");
        append(out, "PRODID:-//Shturman AI//RU");
        append(out, "CALSCALE:GREGORIAN");
        append(out, "METHOD:PUBLISH");
        append(out, fold("X-WR-CALNAME:" + escape(trip.getTitle())));
        append(out, fold("X-WR-TIMEZONE:" + zone.getId()));

        for (DayPlan day : days) {
            List<RoutePoint> points = pointsByDay.getOrDefault(day.getId(), List.of());
            appendDayEvent(out, trip, day, points);
            for (RoutePoint point : points) {
                if (point.getStartTime() != null) {
                    appendPointEvent(out, trip, day, point, zone, now);
                }
            }
        }
        append(out, "END:VCALENDAR");
        return out.toString();
    }

    private void appendDayEvent(StringBuilder out, Trip trip, DayPlan day, List<RoutePoint> points) {
        LocalDate start = day.getDate();
        LocalDate end = start.plusDays(1);
        append(out, "BEGIN:VEVENT");
        append(out, "UID:day-" + day.getId() + "-" + trip.getId() + UID_SUFFIX);
        append(out, "DTSTAMP:" + UTC_FORMAT.withZone(ZoneOffset.UTC).format(Instant.now()));
        append(out, "DTSTART;VALUE=DATE:" + DATE_FORMAT.format(start));
        append(out, "DTEND;VALUE=DATE:" + DATE_FORMAT.format(end));
        String title = day.getTitle() != null && !day.getTitle().isBlank()
                ? day.getTitle()
                : trip.getTitle();
        append(out, fold("SUMMARY:" + escape("День " + day.getDayNumber() + ": " + title)));
        append(out, fold("LOCATION:" + escape(trip.getCity())));
        append(out, fold("DESCRIPTION:" + escape(dayDescription(day, points))));
        append(out, "END:VEVENT");
    }

    private void appendPointEvent(StringBuilder out, Trip trip, DayPlan day, RoutePoint point,
                                  ZoneId zone, Instant now) {
        LocalDateTime start = LocalDateTime.of(day.getDate(), point.getStartTime());
        LocalDateTime end = LocalDateTime.of(day.getDate(), resolveEndTime(point));
        append(out, "BEGIN:VEVENT");
        append(out, "UID:point-" + point.getId() + "-" + trip.getId() + UID_SUFFIX);
        append(out, "DTSTAMP:" + UTC_FORMAT.withZone(ZoneOffset.UTC).format(now));
        append(out, "DTSTART:" + UTC_FORMAT.withZone(ZoneOffset.UTC).format(start.atZone(zone).toInstant()));
        append(out, "DTEND:" + UTC_FORMAT.withZone(ZoneOffset.UTC).format(end.atZone(zone).toInstant()));
        append(out, fold("SUMMARY:" + escape(point.getName())));
        if (point.getAddress() != null && !point.getAddress().isBlank()) {
            append(out, fold("LOCATION:" + escape(trip.getCity() + ", " + point.getAddress())));
        }
        if (point.getLatitude() != null && point.getLongitude() != null) {
            append(out, "GEO:" + plain(point.getLatitude()) + ";" + plain(point.getLongitude()));
        }
        append(out, fold("DESCRIPTION:" + escape(pointDescription(point))));
        append(out, "END:VEVENT");
    }

    private LocalTime resolveEndTime(RoutePoint point) {
        if (point.getEndTime() != null) return point.getEndTime();
        int minutes = point.getDurationMinutes() != null && point.getDurationMinutes() > 0
                ? point.getDurationMinutes() : 60;
        LocalTime end = point.getStartTime().plusMinutes(minutes);
        // Событие не должно переходить на следующие сутки
        return end.isBefore(point.getStartTime()) ? LocalTime.of(23, 59) : end;
    }

    private String dayDescription(DayPlan day, List<RoutePoint> points) {
        StringBuilder description = new StringBuilder();
        if (day.getSummary() != null && !day.getSummary().isBlank()) {
            description.append(day.getSummary().strip()).append("\n\n");
        }
        if (points.isEmpty()) {
            description.append("Точек пока нет.");
        } else {
            description.append("План дня:");
            for (RoutePoint point : points) {
                description.append("\n").append(pointLine(point));
            }
        }
        return description.toString();
    }

    private String pointLine(RoutePoint point) {
        StringBuilder line = new StringBuilder("- ");
        if (point.getStartTime() != null) {
            line.append(TIME_FORMAT.format(point.getStartTime()));
            if (point.getEndTime() != null) line.append("-").append(TIME_FORMAT.format(point.getEndTime()));
            line.append(" ");
        }
        line.append(point.getName());
        if (point.getAddress() != null && !point.getAddress().isBlank()) {
            line.append(" (").append(point.getAddress()).append(")");
        }
        return line.toString();
    }

    private String pointDescription(RoutePoint point) {
        StringBuilder description = new StringBuilder();
        if (point.getDescription() != null && !point.getDescription().isBlank()) {
            description.append(point.getDescription().strip()).append("\n");
        }
        if (point.getTransportMode() != null) {
            description.append("\nДорога: ").append(transportLabel(point.getTransportMode()));
            if (point.getTransportMinutes() != null) description.append(", ").append(point.getTransportMinutes()).append(" мин");
            if (point.getTransportCost() != null) {
                description.append(", ").append(priceText(point.getTransportCost(), point.getLegPrice(), point.getCurrency()));
            }
            if (point.getTransportNote() != null && !point.getTransportNote().isBlank()) {
                description.append(" — ").append(point.getTransportNote());
            }
        }
        if (point.getCostEstimate() != null) {
            description.append("\nЦена: ").append(priceText(point.getCostEstimate(), point.getVisitPrice(), point.getCurrency()));
        }
        return description.toString();
    }

    private String priceText(BigDecimal amount, PriceTerms terms, String currency) {
        String unit = terms.getUnit() == PriceTerms.Unit.PER_GROUP ? "/группу" : "/взр.";
        String currencyLabel = "RUB".equals(currency) ? "₽" : currency;
        StringBuilder text = new StringBuilder(amount.stripTrailingZeros().toPlainString())
                .append(" ").append(currencyLabel).append(unit);
        if (terms.getUnit() == PriceTerms.Unit.PER_PERSON && terms.getChildRate() != null) {
            text.append(", ").append(terms.getChildRate().stripTrailingZeros().toPlainString())
                    .append(" ").append(currencyLabel).append("/реб.");
        }
        for(var rate:terms.getAgeRates()) text.append(", ").append(rate.minAge()).append("–").append(rate.maxAge())
                .append(" лет: ").append(rate.amount().stripTrailingZeros().toPlainString()).append(" ").append(currencyLabel);
        text.append(terms.getQuality() == PriceTerms.Quality.CONFIRMED
                ? " (по источнику владельца)" : " (оценка)");
        return text.toString();
    }

    /** Русское название вида транспорта; незнакомое значение отдаётся как есть. */
    static String transportLabel(TransportMode mode) {
        return TransportLabels.label(mode);
    }

    private ZoneId resolveZone(Trip trip) {
        try {
            return ZoneId.of(trip.getCityTimezone());
        } catch (Exception e) {
            return ZoneId.of("UTC");
        }
    }

    private static String plain(BigDecimal value) {
        return value.setScale(6, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    /** Экранирование по RFC 5545 §3.3.11: backslash, точка с запятой, запятая, перевод строки. */
    static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\r\n", "\\n")
                .replace("\n", "\\n")
                .replace("\r", "\\n");
    }

    /** Перенос строк длиннее 75 октетов: CRLF + пробел (RFC 5545 §3.1). */
    static String fold(String line) {
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= MAX_OCTETS) return line;
        StringBuilder out = new StringBuilder();
        int column = 0;
        int index = 0;
        while (index < line.length()) {
            int codePoint = line.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            int octets = utf8Octets(codePoint);
            if (column + octets > MAX_OCTETS && column > 0) {
                out.append("\r\n ");
                column = 1;
            }
            out.appendCodePoint(codePoint);
            column += octets;
            index += charCount;
        }
        return out.toString();
    }

    private static int utf8Octets(int codePoint) {
        if (codePoint < 0x80) return 1;
        if (codePoint < 0x800) return 2;
        if (codePoint < 0x10000) return 3;
        return 4;
    }

    private static void append(StringBuilder out, String line) {
        out.append(line).append("\r\n");
    }
}
