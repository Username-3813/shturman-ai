package ru.shturmanai.service;

import ru.shturmanai.entity.Trip;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Имя файла .ics строится из названия поездки и безопасно для файловой системы. */
class CalendarExportServiceFileNameTest {

    private Trip trip(String title) {
        Trip trip = new Trip();
        trip.setId(1L);
        trip.setTitle(title);
        return trip;
    }

    @Test
    @DisplayName("обычное название → название + .ics")
    void simpleTitle() {
        assertThat(CalendarExportService.fileName(trip("Выходные в Казани"))).isEqualTo("Выходные в Казани.ics");
    }

    @Test
    @DisplayName("запрещённые символы и переводы строк заменяются пробелом")
    void forbiddenCharactersReplaced() {
        assertThat(CalendarExportService.fileName(trip("Поездка: Москва/Питер?*")))
                .isEqualTo("Поездка Москва Питер.ics");
        assertThat(CalendarExportService.fileName(trip("Путешествие\nв\tКазань")))
                .isEqualTo("Путешествие в Казань.ics");
    }

    @Test
    @DisplayName("null, пустое и пробельное название → «Маршрут.ics»")
    void blankFallback() {
        assertThat(CalendarExportService.fileName(trip(null))).isEqualTo("Маршрут.ics");
        assertThat(CalendarExportService.fileName(trip("   "))).isEqualTo("Маршрут.ics");
        assertThat(CalendarExportService.fileName(trip("///"))).isEqualTo("Маршрут.ics");
    }

    @Test
    @DisplayName("очень длинное название обрезается до 80 символов (+ .ics)")
    void longTitleTruncated() {
        String longTitle = "Очень длинное название поездки ".repeat(10);
        String name = CalendarExportService.fileName(trip(longTitle));
        assertThat(name).endsWith(".ics");
        assertThat(name.length()).isLessThanOrEqualTo(80 + ".ics".length());
    }
}
