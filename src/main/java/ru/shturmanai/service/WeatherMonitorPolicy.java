package ru.shturmanai.service;

import ru.shturmanai.ai.PartialRoutePlanner;
import ru.shturmanai.ai.WeatherRiskEvaluator;
import ru.shturmanai.dto.response.WeatherRebuildPreviewResponse.Risk;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.integration.weather.WeatherForecast;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class WeatherMonitorPolicy {
    private WeatherMonitorPolicy() {}

    record Cadence(int leadHours, int intervalHours, int dailyLimit, int batchSize) {
        static Cadence of(SettingsService settings) {
            return new Cadence(bound(settings.getInt("app.weather.monitor-lead-hours",48),1,72),
                    bound(settings.getInt("app.weather.monitor-interval-hours",6),3,24),
                    bound(settings.getInt("app.weather.monitor-user-checks-per-day",8),1,24),
                    bound(settings.getInt("app.weather.monitor-batch-size",4),1,10));
        }
        private static int bound(int value,int min,int max) { return Math.min(max,Math.max(min,value)); }
    }

    static void validateSetting(String key,String value,String reason) {
        if (reason==null || reason.isBlank() || reason.length()>500 || value==null)
            throw new ru.shturmanai.exception.BadRequestException("Укажи причину изменения мониторинга");
        String v=value.trim();
        if ("app.weather.monitor-enabled".equals(key)) {
            if (!Set.of("true","false").contains(v.toLowerCase(Locale.ROOT)))
                throw new ru.shturmanai.exception.BadRequestException("Ожидается true или false");
            return;
        }
        int[] range=switch(key) {
            case "app.weather.monitor-lead-hours" -> new int[]{1,72};
            case "app.weather.monitor-interval-hours" -> new int[]{3,24};
            case "app.weather.monitor-user-checks-per-day" -> new int[]{1,24};
            case "app.weather.monitor-batch-size" -> new int[]{1,10};
            default -> throw new ru.shturmanai.exception.BadRequestException("Неизвестная настройка мониторинга");
        };
        try {
            int number=Integer.parseInt(v);
            if (number<range[0] || number>range[1]) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new ru.shturmanai.exception.BadRequestException("Недопустимый лимит или интервал мониторинга");
        }
    }

    static Instant arrival(Trip trip) {
        return trip.getStartDate().atTime(trip.getArrivalTime()==null?LocalTime.MIDNIGHT:trip.getArrivalTime())
                .atZone(ZoneId.of(trip.getCityTimezone())).toInstant();
    }
    static Instant departure(Trip trip) {
        LocalDateTime end=trip.getDepartureTime()==null?trip.getEndDate().plusDays(1).atStartOfDay()
                :trip.getEndDate().atTime(trip.getDepartureTime());
        return end.atZone(ZoneId.of(trip.getCityTimezone())).toInstant();
    }
    static Instant next(Trip trip, Instant now, Instant forecastAt, Cadence cadence, boolean available) {
        Instant start=arrival(trip);
        if (available && now.isBefore(start)) return start;
        Instant next=(available?forecastAt:now).plus(Duration.ofHours(cadence.intervalHours()));
        // Снимок ручной проверки может подходить к концу срока; не запускаем горячий цикл.
        if (next.isBefore(now.plusSeconds(60))) next=now.plusSeconds(60);
        return now.isBefore(start) && next.isAfter(start)?start:next;
    }

    static WeatherRiskEvaluator.Thresholds thresholds(SettingsService settings) {
        return new WeatherRiskEvaluator.Thresholds(
                decimal(settings,"rebuild-precipitation-mm",1,0.1,50),
                (int)decimal(settings,"rebuild-precipitation-probability",70,1,100),
                decimal(settings,"rebuild-wind-kmh",40,10,150),
                decimal(settings,"rebuild-cold-c",-15,-60,0),
                decimal(settings,"rebuild-heat-c",32,20,60));
    }
    private static double decimal(SettingsService settings,String key,double base,double min,double max) {
        double value=settings.getDecimal("app.weather."+key,BigDecimal.valueOf(base)).doubleValue();
        return Double.isFinite(value) && value>=min && value<=max ? value : base;
    }

    record Assessment(boolean available, List<Risk> risks) {
        boolean incomplete() { return risks.stream().anyMatch(Risk::incompleteForecast); }
        List<Risk> adverse() { return risks.stream().filter(r->!r.reasons().isEmpty()).toList(); }
    }
    static Assessment assess(Trip trip, List<WeatherPreviewStore.DaySlots> days, WeatherForecast forecast,
                             WeatherRiskEvaluator.Thresholds thresholds, Instant at) {
        var evaluator=new WeatherRiskEvaluator(forecast,trip.getCityTimezone(),thresholds);
        if (!evaluator.available()) return new Assessment(false,List.of());
        var now=LocalDateTime.ofInstant(at,ZoneId.of(trip.getCityTimezone()));
        List<Risk> reports=new ArrayList<>();
        for (var day:days) for (var point:day.points()) {
            var risk=evaluator.assess(day.date(),point,now);
            if (!risk.adverse() && !risk.incomplete()) continue;
            reports.add(new Risk(day.id(),point.getId(),day.date(),point.getName(),point.getExposure().name(),
                    point.getStartTime(),point.getEndTime(),risk.reasons(),risk.incomplete(),
                    !PartialRoutePlanner.canAttemptPoint(day.points(),point.getId(),day.date(),now)));
        }
        return new Assessment(true,List.copyOf(reports));
    }
}
