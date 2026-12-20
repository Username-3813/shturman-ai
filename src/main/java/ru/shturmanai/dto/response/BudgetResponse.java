package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

@Schema(description = "Бюджет поездки")
public record BudgetResponse(
        Long tripId,
        @Schema(description = "Общий бюджет на группу, рубли") BigDecimal totalBudget,
        @Schema(description = "Запланированные расходы группы, рубли") BigDecimal plannedExpenses,
        @Schema(description = "Остаток, рубли. Может быть отрицательным") BigDecimal remaining,
        @Schema(description = "true, если расходы превышают бюджет") boolean overBudget,
        @Schema(description = "Расходы группы по категориям: TRANSPORT, FOOD, TICKETS, OTHER")
        Map<String, BigDecimal> byCategory,
        @Schema(description = "Время расчета, UTC") Instant calculatedAt
) {
}