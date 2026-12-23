package ru.shturmanai.ai;

import ru.shturmanai.entity.PlaceExposure;
import ru.shturmanai.integration.catalog.CatalogPlace;
import java.util.Locale;

/** Консервативная классификация только по рубрикам каталога. Не определяет доступность здания. */
public final class PlaceExposureClassifier {
    private PlaceExposureClassifier() {}
    public static PlaceExposure classify(CatalogPlace place) {
        if (place == null || place.rubrics() == null) return PlaceExposure.UNKNOWN;
        boolean inside = false, outside = false, mixed = false;
        for (String value : place.rubrics()) {
            if (value == null) continue;
            String s = value.toLowerCase(Locale.ROOT).replace('ё','е');
            if (contains(s, "музей-заповедник", "музеи-заповедники", "под открытым небом", "на открытом воздухе", "открытые площадки", "парк-музей", "аквапарк", "зоопарк", "парк развлеч", "ботаническ", "усадьб", "архитектурн"))
                mixed = true;
            if (contains(s, "музе", "выставочные залы", "картинные галереи", "библиотек", "кинотеатр", "театр"))
                inside = true;
            if (contains(s, "парки", "сквер", "набережн", "пляж", "памятник", "смотровые площадки"))
                outside = true;
        }
        if (mixed || inside && outside) return PlaceExposure.MIXED;
        if (inside) return PlaceExposure.INDOOR;
        if (outside) return PlaceExposure.OUTDOOR;
        return PlaceExposure.UNKNOWN;
    }
    private static boolean contains(String value, String... words) {
        for (String word : words) if (value.contains(word)) return true;
        return false;
    }
}
