package ru.shturmanai.export;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

public record PdfExportData(
        Long tripId,
        Long exportId,
        String title,
        String city,
        LocalDate startDate,
        LocalDate endDate,
        int peopleCount,
        List<String> interests,
        List<Day> days,
        BigDecimal totalBudget,
        BigDecimal plannedExpenses,
        BigDecimal remaining,
        Map<String, BigDecimal> byCategory
) {

    public record Day(int number, LocalDate date, String title, String summary, List<Point> points) {
    }

    public record Point(LocalTime start, LocalTime end, String name, String address, BigDecimal cost,
                        String transport, Integer transportMinutes, BigDecimal transportCost) {
    }
}