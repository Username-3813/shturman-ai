package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Бюджет поездки по ТЗ 5.0, раздел 0.5: пороги, известные и неизвестные
 * статьи, факт, прогноз и остаток. Проживание и междугородние билеты не
 * входят (ФТ-070).
 */
@Schema(description = "Бюджет поездки с порогами 0.5")
public record BudgetResponse(
        Long tripId,
        @Schema(description = "Общий бюджет на группу, рубли") BigDecimal totalBudget,
        @Schema(description = "Прогноз: факт + неоплаченные плановые расходы, рубли") BigDecimal plannedExpenses,
        @Schema(description = "Остаток = бюджет − факт, рубли. Может быть отрицательным") BigDecimal remaining,
        @Schema(description = "true, если факт превышает бюджет") boolean overBudget,

        @Schema(description = "Состояние порогов 0.5: GREEN, YELLOW, ORANGE, RED") String state,
        @Schema(description = "Человекочитаемое состояние") String stateLabel,
        @Schema(description = "ORANGE: ожидается подтверждение владельца") boolean requiresOwnerConfirmation,

        @Schema(description = "Известные плановые расходы по категориям") Map<String, BigDecimal> plannedByCategory,
        @Schema(description = "Фактические расходы по категориям") Map<String, BigDecimal> factByCategory,
        @Schema(description = "Число неизвестных статей по категориям") Map<String, Integer> unknownByCategory,

        @Schema(description = "Сумма факта, рубли") BigDecimal factTotal,
        @Schema(description = "Прогноз, рубли") BigDecimal forecast,
        @Schema(description = "Известных статей") int knownArticles,
        @Schema(description = "Неизвестных статей") int unknownArticles,
        @Schema(description = "Подпись полноты расчёта, например «Известно 7 из 9 статей»") String knownShares,

        @Schema(description = "Предупреждения: BUDGET_EXCEEDED, COST_UNKNOWN и др.") List<String> warnings,
        @Schema(description = "Время расчёта, UTC") Instant calculatedAt, String revision, boolean forecastOverBudget, BudgetBreakdown breakdown
) {
}
