package ru.shturmanai.ai;

import java.time.LocalDate;
import java.time.LocalTime;
import java.math.BigDecimal;
import java.util.List;

/** Снимок ограничений для конкретной задачи. Все часы локальные для города поездки. */
public record PlanningConstraints(LocalTime arrivalTime, LocalTime departureTime,
                                  List<String> requiredIds, boolean allowRevisit, TripLogistics logistics, DailyPlanningSettings dailyPlanning) {
    public static final PlanningConstraints DEFAULT = new PlanningConstraints(null, null, List.of(), false);

    public PlanningConstraints(LocalTime arrivalTime, LocalTime departureTime, List<String> requiredIds, boolean allowRevisit) {
        this(arrivalTime, departureTime, requiredIds, allowRevisit, null,null);
    }

    public PlanningConstraints(LocalTime arrivalTime,LocalTime departureTime,List<String> requiredIds,boolean allowRevisit,TripLogistics logistics) {
        this(arrivalTime,departureTime,requiredIds,allowRevisit,logistics,null);
    }

    public PlanningConstraints {
        requiredIds = requiredIds == null ? List.of() : List.copyOf(requiredIds);
        if (logistics != null) logistics = logistics.withoutLabels();
        if(dailyPlanning!=null) dailyPlanning=dailyPlanning.snapshot();
    }

    public int start(LocalDate day, LocalDate firstDay) {
        int base = ServerRulesRouteBuilder.DAY_START.toSecondOfDay() / 60;
        int reserve = logistics == null || logistics.arrival() == null ? 0 : logistics.arrival().reserveMinutes();
        return day.equals(firstDay) && arrivalTime != null
                ? Math.max(base, (arrivalTime.toSecondOfDay() + 59) / 60 + reserve) : base;
    }

    public int end(LocalDate day, LocalDate lastDay) {
        int base = ServerRulesRouteBuilder.DAY_END.toSecondOfDay() / 60;
        int reserve = logistics == null || logistics.departure() == null ? 0 : logistics.departure().reserveMinutes();
        return day.equals(lastDay) && departureTime != null
                ? Math.min(base, departureTime.toSecondOfDay() / 60 - reserve) : base;
    }

    public void validateWindow(LocalDate first, LocalDate last) {
        if (logistics != null) {
            logistics.validateDates(first,last);
            if ((logistics.arrival() != null && arrivalTime == null) || (logistics.departure() != null && departureTime == null))
                throw new IllegalArgumentException("Для пункта прибытия или отправления требуется время");
        }
        for (LocalDate day=first; !day.isAfter(last); day=day.plusDays(1))
            if (start(day,first)>=end(day,last)) throw new IllegalArgumentException("Нет доступного окна планирования: "+day);
    }

    /** NULL для старых поездок сохраняет прежнюю оценку от центра; явная настройка без адреса её исключает. */
    public TripLogistics.Position origin(LocalDate day, LocalDate first, BigDecimal cityLat, BigDecimal cityLon) {
        if (logistics != null) return logistics.origin(day,first);
        return cityLat==null || cityLon==null?null:new TripLogistics.Position(cityLat,cityLon,null);
    }

    public TripLogistics.Position destination(LocalDate day, LocalDate last) {
        return logistics == null ? null : logistics.destination(day,last);
    }
}
