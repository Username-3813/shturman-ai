package ru.shturmanai.ai;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** Снимок ограничений для конкретной задачи. Все часы локальные для города поездки. */
public record PlanningConstraints(LocalTime arrivalTime, LocalTime departureTime,
                                  List<String> requiredIds, boolean allowRevisit) {
    public static final PlanningConstraints DEFAULT = new PlanningConstraints(null, null, List.of(), false);

    public PlanningConstraints {
        requiredIds = requiredIds == null ? List.of() : List.copyOf(requiredIds);
    }

    public int start(LocalDate day, LocalDate firstDay) {
        int base = ServerRulesRouteBuilder.DAY_START.toSecondOfDay() / 60;
        return day.equals(firstDay) && arrivalTime != null
                ? Math.max(base, (arrivalTime.toSecondOfDay() + 59) / 60) : base;
    }

    public int end(LocalDate day, LocalDate lastDay) {
        int base = ServerRulesRouteBuilder.DAY_END.toSecondOfDay() / 60;
        return day.equals(lastDay) && departureTime != null
                ? Math.min(base, departureTime.toSecondOfDay() / 60) : base;
    }
}
