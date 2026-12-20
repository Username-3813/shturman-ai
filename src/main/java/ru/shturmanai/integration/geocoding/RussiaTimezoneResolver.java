package ru.shturmanai.integration.geocoding;

import java.util.List;

public final class RussiaTimezoneResolver {

    private record Reference(String zone, double latitude, double longitude) {
    }

    private static final List<Reference> REFERENCES = List.of(
            new Reference("Europe/Kaliningrad", 54.7104, 20.4522),
            new Reference("Europe/Moscow", 55.7558, 37.6173),
            new Reference("Europe/Moscow", 59.9388, 30.3150),
            new Reference("Europe/Moscow", 68.9585, 33.0827),
            new Reference("Europe/Moscow", 64.5393, 40.5169),
            new Reference("Europe/Moscow", 61.6688, 50.8358),
            new Reference("Europe/Moscow", 54.7826, 32.0453),
            new Reference("Europe/Moscow", 51.6608, 39.2003),
            new Reference("Europe/Moscow", 47.2221, 39.7204),
            new Reference("Europe/Moscow", 45.0355, 38.9753),
            new Reference("Europe/Moscow", 43.5855, 39.7231),
            new Reference("Europe/Moscow", 45.0428, 41.9734),
            new Reference("Europe/Moscow", 42.9849, 47.5047),
            new Reference("Europe/Moscow", 56.3269, 44.0060),
            new Reference("Europe/Moscow", 55.7961, 49.1064),
            new Reference("Europe/Moscow", 56.1439, 47.2489),
            new Reference("Europe/Moscow", 54.1874, 45.1839),
            new Reference("Europe/Moscow", 53.1950, 45.0183),
            new Reference("Europe/Kirov", 58.6036, 49.6680),
            new Reference("Europe/Simferopol", 44.9521, 34.1024),
            new Reference("Europe/Volgograd", 48.7080, 44.5133),
            new Reference("Europe/Astrakhan", 46.3497, 48.0408),
            new Reference("Europe/Saratov", 51.5336, 46.0343),
            new Reference("Europe/Ulyanovsk", 54.3142, 48.4031),
            new Reference("Europe/Samara", 53.1959, 50.1002),
            new Reference("Europe/Samara", 56.8498, 53.2045),
            new Reference("Asia/Yekaterinburg", 56.8380, 60.5975),
            new Reference("Asia/Yekaterinburg", 54.7388, 55.9721),
            new Reference("Asia/Yekaterinburg", 58.0105, 56.2294),
            new Reference("Asia/Yekaterinburg", 51.7682, 55.0970),
            new Reference("Asia/Yekaterinburg", 55.1644, 61.4368),
            new Reference("Asia/Yekaterinburg", 55.4410, 65.3411),
            new Reference("Asia/Yekaterinburg", 57.1530, 65.5343),
            new Reference("Asia/Yekaterinburg", 61.0042, 69.0019),
            new Reference("Asia/Yekaterinburg", 66.5299, 66.6019),
            new Reference("Asia/Omsk", 54.9885, 73.3242),
            new Reference("Asia/Novosibirsk", 55.0302, 82.9204),
            new Reference("Asia/Barnaul", 53.3548, 83.7698),
            new Reference("Asia/Tomsk", 56.4846, 84.9476),
            new Reference("Asia/Novokuznetsk", 53.7557, 87.1099),
            new Reference("Asia/Krasnoyarsk", 56.0106, 92.8526),
            new Reference("Asia/Krasnoyarsk", 69.3558, 88.1893),
            new Reference("Asia/Krasnoyarsk", 51.7191, 94.4378),
            new Reference("Asia/Irkutsk", 52.2896, 104.2806),
            new Reference("Asia/Irkutsk", 51.8335, 107.5841),
            new Reference("Asia/Chita", 52.0340, 113.4994),
            new Reference("Asia/Yakutsk", 62.0355, 129.6755),
            new Reference("Asia/Vladivostok", 43.1155, 131.8855),
            new Reference("Asia/Vladivostok", 48.4802, 135.0719),
            new Reference("Asia/Sakhalin", 46.9591, 142.7380),
            new Reference("Asia/Magadan", 59.5638, 150.8035),
            new Reference("Asia/Kamchatka", 53.0245, 158.6433),
            new Reference("Asia/Anadyr", 64.7337, 177.5169)
    );

    private RussiaTimezoneResolver() {
    }

    public static String resolve(double latitude, double longitude) {
        Reference best = REFERENCES.get(0);
        double bestDistance = Double.MAX_VALUE;
        for (Reference reference : REFERENCES) {
            double distance = distanceKm(latitude, longitude, reference.latitude(), reference.longitude());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = reference;
            }
        }
        return best.zone();
    }

    private static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * 6371 * Math.asin(Math.sqrt(a));
    }
}