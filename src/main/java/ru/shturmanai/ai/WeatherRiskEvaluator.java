package ru.shturmanai.ai;

import ru.shturmanai.entity.PlaceExposure;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.integration.weather.WeatherForecast;

import java.time.*;
import java.util.*;

/** Правила комфорта для планирования, не метеопредупреждения и не гарантия безопасности. */
public final class WeatherRiskEvaluator {
    public record Thresholds(double precipitationMm, int precipitationProbability,
                             double windKmh, double coldC, double heatC) {
        public static final Thresholds DEFAULT = new Thresholds(1,70,40,-15,32);
    }
    public record Risk(List<String> reasons, boolean incomplete) {
        public boolean adverse() { return !reasons.isEmpty(); }
    }

    private final Map<LocalDateTime, WeatherForecast.HourForecast> hours = new HashMap<>();
    private final Thresholds thresholds;

    public WeatherRiskEvaluator(WeatherForecast forecast, String timezone, Thresholds thresholds) {
        this.thresholds = thresholds;
        if (forecast == null || forecast.timezone() == null) return;
        try {
            if (!ZoneId.of(timezone).getRules().equals(ZoneId.of(forecast.timezone()).getRules())) return;
        } catch (DateTimeException e) { return; }
        for (var hour : forecast.hours()) {
            if (hour == null || hour.time() == null) continue;
            if (hours.putIfAbsent(hour.time(), hour) != null) {
                hours.clear();
                return;
            }
        }
    }

    public boolean available() { return !hours.isEmpty(); }

    public Risk assess(LocalDate date, RoutePoint point, LocalDateTime now) {
        if (point.getExposure() == PlaceExposure.INDOOR || point.isVisited()
                || point.getStartTime() == null || point.getEndTime() == null
                || !point.getEndTime().isAfter(point.getStartTime())
                || !date.atTime(point.getEndTime()).isAfter(now)) return new Risk(List.of(), false);

        var scheduledStart = date.atTime(point.getStartTime());
        var start = scheduledStart.isBefore(now) ? now : scheduledStart;
        var end = date.atTime(point.getEndTime());
        var cursor = start.truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        Set<String> reasons = new LinkedHashSet<>();
        boolean incomplete = false;
        while (cursor.isBefore(end)) {
            var a = hours.get(cursor);
            var b = hours.get(cursor.plusHours(1));
            // Осадки и вероятность в Open-Meteo относятся к предыдущему часу.
            if (b == null || b.precipitation() == null || b.precipitation().signum()<0
                    || b.precipitationProb() == null || b.precipitationProb()<0 || b.precipitationProb()>100) incomplete = true;
            if (b != null) {
                if (b.precipitation() != null && b.precipitation().doubleValue() >= thresholds.precipitationMm())
                    reasons.add("PRECIPITATION");
                if (b.precipitationProb() != null && b.precipitationProb() >= thresholds.precipitationProbability()
                        && b.precipitationProb() <= 100) reasons.add("PRECIPITATION_PROBABILITY");
            }
            // Для мгновенных величин проверяем обе границы часового интервала.
            for (var h : new WeatherForecast.HourForecast[]{a,b}) {
                if (h == null || h.temperature() == null || h.windSpeed() == null || h.windSpeed().signum()<0
                        || h.weatherCode() == null || !Set.of(0,1,2,3,45,48,51,53,55,56,57,61,63,65,66,67,
                        71,73,75,77,80,81,82,85,86,95,96,99).contains(h.weatherCode())) incomplete = true;
                if (h == null) continue;
                if (h.temperature() != null) {
                    if (h.temperature().doubleValue() <= thresholds.coldC()) reasons.add("COLD");
                    if (h.temperature().doubleValue() >= thresholds.heatC()) reasons.add("HEAT");
                }
                if (h.windSpeed() != null && h.windSpeed().doubleValue() >= thresholds.windKmh()) reasons.add("WIND");
                Integer code = h.weatherCode();
                if (code != null && (code == 95 || code == 96 || code == 99)) reasons.add("THUNDERSTORM");
                if (code != null && Set.of(56,57,65,66,67,75,82,86).contains(code)) reasons.add("INTENSE_OR_FREEZING_PRECIPITATION");
            }
            cursor = cursor.plusHours(1);
        }
        return new Risk(List.copyOf(reasons), incomplete);
    }
}
