package ru.shturmanai.export;

import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.PriceTerms;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IcsCalendarBuilderTest {

    private final IcsCalendarBuilder builder = new IcsCalendarBuilder();

    private Trip trip() {
        Trip trip = new Trip();
        trip.setId(1L);
        trip.setOwnerId(7L);
        trip.setTitle("Выходные в Казани");
        trip.setCity("Казань");
        trip.setCityLatitude(new BigDecimal("55.796289"));
        trip.setCityLongitude(new BigDecimal("49.108795"));
        trip.setCityTimezone("Europe/Moscow");
        trip.setStartDate(LocalDate.of(2026, 5, 1));
        trip.setEndDate(LocalDate.of(2026, 5, 2));
        return trip;
    }

    private DayPlan day(Long id, int number, String title) {
        DayPlan day = new DayPlan();
        day.setId(id);
        day.setTripId(1L);
        day.setDayNumber(number);
        day.setDate(LocalDate.of(2026, 5, number));
        day.setTitle(title);
        day.setSummary("Обзор дня " + number);
        return day;
    }

    private RoutePoint point(Long id, Long dayId, String name, String address, LocalTime start, LocalTime end) {
        RoutePoint point = new RoutePoint();
        point.setId(id);
        point.setDayPlanId(dayId);
        point.setType(PointType.ATTRACTION);
        point.setName(name);
        point.setAddress(address);
        point.setLatitude(new BigDecimal("55.796289"));
        point.setLongitude(new BigDecimal("49.108795"));
        point.setStartTime(start);
        point.setEndTime(end);
        point.setCostEstimate(new BigDecimal("150.00"));
        point.setOrderIndex(1);
        point.setSource(PointSource.AI);
        return point;
    }

    @Test
    @DisplayName("шапка VCALENDAR: VERSION, PRODID, CALSCALE, X-WR-CALNAME, X-WR-TIMEZONE")
    void header() {
        Trip trip = trip();
        String ics = builder.build(trip, List.of(), Map.of(), InstantStub.now());
        assertThat(ics).startsWith("BEGIN:VCALENDAR\r\n");
        assertThat(ics).contains("VERSION:2.0\r\n");
        assertThat(ics).contains("PRODID:-//Shturman AI//RU\r\n");
        assertThat(ics).contains("CALSCALE:GREGORIAN\r\n");
        assertThat(ics).contains("X-WR-CALNAME:Выходные в Казани\r\n");
        assertThat(ics).contains("X-WR-TIMEZONE:Europe/Moscow\r\n");
        assertThat(ics).endsWith("END:VCALENDAR\r\n");
    }

    @Test
    @DisplayName("событие дня «на весь день»: DTSTART;VALUE=DATE и DTEND на следующий день")
    void allDayEvent() {
        Trip trip = trip();
        DayPlan day = day(10L, 1, "Первый день");
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of()), InstantStub.now());
        assertThat(ics).contains("DTSTART;VALUE=DATE:20260501\r\n");
        assertThat(ics).contains("DTEND;VALUE=DATE:20260502\r\n");
        assertThat(ics).contains("SUMMARY:День 1: Первый день\r\n");
        assertThat(ics).contains("UID:day-10-1@shturman-ai\r\n");
        assertThat(ics).contains("LOCATION:Казань\r\n");
    }

    @Test
    @DisplayName("точка с временем: DTSTART/DTEND в UTC (Moscow +3)")
    void timedEventUtc() {
        Trip trip = trip();
        DayPlan day = day(10L, 1, "День");
        RoutePoint point = point(20L, 10L, "Казанский кремль", "ул. Кремлёвская, 1",
                LocalTime.of(10, 0), LocalTime.of(12, 30));
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of(point)), InstantStub.now());
        assertThat(ics).contains("UID:point-20-1@shturman-ai\r\n");
        assertThat(ics).contains("DTSTART:20260501T070000Z\r\n");
        assertThat(ics).contains("DTEND:20260501T093000Z\r\n");
        assertThat(ics).contains("SUMMARY:Казанский кремль\r\n");
        assertThat(ics).contains("LOCATION:Казань\\, ул. Кремлёвская\\, 1\r\n");
        assertThat(ics).contains("GEO:55.796289;49.108795\r\n");
    }

    @Test
    @DisplayName("без endTime → durationMinutes; без duration → 60 минут")
    void endTimeFallbacks() {
        Trip trip = trip();
        DayPlan day = day(10L, 1, "День");
        RoutePoint withDuration = point(20L, 10L, "A", null, LocalTime.of(9, 0), null);
        withDuration.setDurationMinutes(45);
        RoutePoint defaultDuration = point(21L, 10L, "B", null, LocalTime.of(14, 0), null);
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of(withDuration, defaultDuration)), InstantStub.now());
        // 09:00–09:45 в Москве → 06:00–06:45 UTC; 14:00–15:00 в Москве → 11:00–12:00 UTC
        assertThat(ics).contains("DTEND:20260501T064500Z\r\n");
        assertThat(ics).contains("DTEND:20260501T120000Z\r\n");
    }

    @Test
    @DisplayName("точка без времени не даёт VEVENT, но попадает в описание дня")
    void untimedPointInDayDescription() {
        Trip trip = trip();
        DayPlan day = day(10L, 1, "День");
        RoutePoint untimed = point(20L, 10L, "Свободная точка", null, null, null);
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of(untimed)), InstantStub.now());
        assertThat(ics).doesNotContain("UID:point-20");
        String unfolded = ics.replace("\r\n ", "");
        assertThat(unfolded).contains("- Свободная точка");
        assertThat(unfolded).contains("План дня:");
    }

    @Test
    @DisplayName("экранирование: запятые, точка с запятой, переносы строк")
    void escaping() {
        assertThat(IcsCalendarBuilder.escape("Кремль, площадка; этап 1")).isEqualTo("Кремль\\, площадка\\; этап 1");
        assertThat(IcsCalendarBuilder.escape("строка1\nстрока2")).isEqualTo("строка1\\nстрока2");
        assertThat(IcsCalendarBuilder.escape("об\\ратный")).isEqualTo("об\\\\ратный");
        assertThat(IcsCalendarBuilder.escape(null)).isEmpty();
    }

    @Test
    @DisplayName("описание события: описание точки, дорога (по-русски) и цена")
    void pointDescriptionContent() {
        Trip trip = trip();
        DayPlan day = day(10L, 1, "День");
        RoutePoint point = point(20L, 10L, "Музей", null, LocalTime.of(10, 0), null);
        point.setDescription("Главный музей города");
        point.setTransportMode(TransportMode.METRO);
        point.setTransportMinutes(15);
        point.setTransportCost(new BigDecimal("60.00"));
        point.setTransportNote("фиолетовая ветка до ст. «Кремлёвская»");
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of(point)), InstantStub.now());
        String unfolded = ics.replace("\r\n ", "");
        assertThat(unfolded).contains("Главный музей города\\n\\nДорога: метро\\, 15 мин\\, 60 ₽/взр. (оценка) — фиолетовая ветка до ст. «Кремлёвская»");
        assertThat(unfolded).contains("Цена: 150 ₽/взр. (оценка)");
        assertThat(unfolded).doesNotContain("METRO");

        point.setVisitPrice(new PriceTerms(PriceTerms.Quality.CONFIRMED, PriceTerms.Unit.PER_PERSON,
                BigDecimal.ZERO, "Прайс музея", LocalDate.of(2026, 4, 20)));
        point.setTransportMode(TransportMode.TAXI);
        point.setTransportCost(new BigDecimal("400"));
        point.setLegPrice(new PriceTerms(PriceTerms.Quality.CONFIRMED, PriceTerms.Unit.PER_GROUP,
                null, "Тариф перевозчика", LocalDate.of(2026, 4, 20)));
        String confirmed = builder.build(trip, List.of(day), Map.of(10L, List.of(point)), InstantStub.now())
                .replace("\r\n ", "");
        assertThat(confirmed).contains("400 ₽/группу (по источнику владельца)");
        assertThat(confirmed).contains("Цена: 150 ₽/взр.\\, 0 ₽/реб. (по источнику владельца)");
    }

    @Test
    @DisplayName("русские названия всех видов транспорта, без английских кодов")
    void transportLabelsInRussian() {
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.WALK)).isEqualTo("пешком");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.METRO)).isEqualTo("метро");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.BUS)).isEqualTo("автобус");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.TROLLEY)).isEqualTo("троллейбус");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.TRAM)).isEqualTo("трамвай");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.TAXI)).isEqualTo("такси");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.CAR)).isEqualTo("на машине");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.TRAIN)).isEqualTo("поезд или электричка");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.BIKE)).isEqualTo("велосипед");
        assertThat(IcsCalendarBuilder.transportLabel(TransportMode.OTHER)).isEqualTo("другой транспорт");
        for (TransportMode mode : TransportMode.values()) {
            assertThat(IcsCalendarBuilder.transportLabel(mode)).isNotEqualTo(mode.name());
        }
    }

    @Test
    @DisplayName("fold: все строки не длиннее 75 октетов, продолжение начинается с пробела")
    void foldingOctets() {
        String longLine = "DESCRIPTION:" + "казанский кремль и башня сююмбике ".repeat(12);
        String folded = IcsCalendarBuilder.fold(longLine);
        for (String line : folded.split("\r\n", -1)) {
            assertThat(line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(75);
        }
        String[] lines = folded.split("\r\n", -1);
        for (int i = 1; i < lines.length; i++) {
            assertThat(lines[i]).startsWith(" ");
        }
        assertThat(folded.replace("\r\n ", "")).isEqualTo(longLine);
    }

    @Test
    @DisplayName("весь файл: только CRLF-переводы строк, ни одной длиной строки > 75 октетов")
    void wholeFileFoldedAndCrlf() {
        Trip trip = trip();
        DayPlan day = day(10L, 1, "Очень длинное название дня: прогулка по кремлю и набережной озера Кабан");
        RoutePoint point = point(20L, 10L, "Музей с очень длинным названием национальной культуры Республики Татарстан",
                "улица с очень длинным названием, дом 123, корпус 456, строение 789",
                LocalTime.of(10, 0), null);
        point.setDescription("Описание с большим количеством слов, которое точно должно быть перенесено, потому что длинное");
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of(point)), InstantStub.now());
        String withoutCrlf = ics.replace("\r\n", "");
        assertThat(withoutCrlf).doesNotContain("\n").doesNotContain("\r");
        for (String line : ics.split("\r\n", -1)) {
            assertThat(line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(75);
        }
    }

    @Test
    @DisplayName("недействительная таймзона → UTC (время события = локальному)")
    void invalidTimezoneFallback() {
        Trip trip = trip();
        trip.setCityTimezone("Not/Valid");
        DayPlan day = day(10L, 1, "День");
        RoutePoint point = point(20L, 10L, "Место", null, LocalTime.of(10, 0), null);
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of(point)), InstantStub.now());
        assertThat(ics).contains("DTSTART:20260501T100000Z\r\n");
        assertThat(ics).contains("X-WR-TIMEZONE:UTC\r\n");
    }

    @Test
    @DisplayName("DTSTAMP присутствует у всех событий")
    void dtstampPresent() {
        Trip trip = trip();
        DayPlan day = day(10L, 1, "День");
        RoutePoint point = point(20L, 10L, "Место", null, LocalTime.of(10, 0), null);
        String ics = builder.build(trip, List.of(day), Map.of(10L, List.of(point)), InstantStub.now());
        assertThat(ics.split("DTSTAMP:", -1).length - 1).isEqualTo(2);
    }

    /** Фиксированный момент для детерминированных тестов. */
    private static final class InstantStub {
        static java.time.Instant now() {
            return java.time.Instant.parse("2026-04-20T12:00:00Z");
        }
    }
}
