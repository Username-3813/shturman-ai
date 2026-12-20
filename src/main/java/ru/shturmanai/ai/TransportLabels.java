package ru.shturmanai.ai;

import java.util.Map;

/**
 * Человекочитаемые русские названия видов транспорта.
 * Единый источник для экспорта в календарь, PDF и контекста AI-чата.
 */
public final class TransportLabels {

    private static final Map<TransportMode, String> LABELS = Map.of(
            TransportMode.WALK, "пешком",
            TransportMode.METRO, "метро",
            TransportMode.BUS, "автобус",
            TransportMode.TROLLEY, "троллейбус",
            TransportMode.TRAM, "трамвай",
            TransportMode.TAXI, "такси",
            TransportMode.CAR, "на машине",
            TransportMode.TRAIN, "поезд или электричка",
            TransportMode.BIKE, "велосипед",
            TransportMode.OTHER, "другой транспорт");

    private TransportLabels() {
    }

    /** Русское название вида транспорта; незнакомое значение отдаётся как есть. */
    public static String label(TransportMode mode) {
        return LABELS.getOrDefault(mode, mode.name());
    }
}
