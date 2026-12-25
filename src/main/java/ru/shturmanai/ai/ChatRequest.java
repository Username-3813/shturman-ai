package ru.shturmanai.ai;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record ChatRequest(
        Long tripId,
        String city,
        BigDecimal budget,
        int peopleCount,
        List<String> interests,
        BigDecimal plannedExpenses,
        BigDecimal remaining,
        Long dayPlanId,
        String message,
        List<HistoryItem> history,
        List<Day> days,
        TripSettings tripSettings,
        GroupTravelInterests.Hints groupInterests
) {
    public ChatRequest(Long tripId,String city,BigDecimal budget,int peopleCount,List<String> interests,
                       BigDecimal plannedExpenses,BigDecimal remaining,Long dayPlanId,String message,
                       List<HistoryItem> history,List<Day> days) {
        this(tripId,city,budget,peopleCount,interests,plannedExpenses,remaining,dayPlanId,message,history,days,null,null);
    }

    public ChatRequest(Long tripId,String city,BigDecimal budget,int peopleCount,List<String> interests,
                       BigDecimal plannedExpenses,BigDecimal remaining,Long dayPlanId,String message,
                       List<HistoryItem> history,List<Day> days,TripSettings tripSettings) {
        this(tripId,city,budget,peopleCount,interests,plannedExpenses,remaining,dayPlanId,message,history,days,tripSettings,null);
    }

    /** Актуальные условия поездки важнее сохранённых личных предпочтений. */
    public record TripSettings(Pace pace,String transportPreference,int maxDailyWalkingKm,
                               LocalTime arrivalTime,LocalTime departureTime) {}


    public record HistoryItem(String senderType, String content) {
    }

    public record Day(Long id, LocalDate date, String title, List<Point> points) {
    }

    public record Point(
            Long id,
            String type,
            String name,
            String address,
            LocalTime startTime,
            LocalTime endTime,
            BigDecimal costEstimate,
            String description,
            String transportFromPrevious
    ) {
    }
}