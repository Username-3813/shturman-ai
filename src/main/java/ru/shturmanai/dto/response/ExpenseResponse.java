package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.shturmanai.entity.Expense;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;

@Schema(description = "Фактический расход поездки (0.5)")
public record ExpenseResponse(
        Long id,
        Long tripId,
        Long dayPlanId,
        @Schema(description = "Категория: FOOD, TICKETS, TRANSPORT, ENTERTAINMENT, OTHER") String category,
        @Schema(description = "Сумма, рубли") BigDecimal amount,
        String currency,
        @Schema(description = "Заметка") String note,
        @Schema(description = "Источник записи: MANUAL или CHAT") String source,
        Instant createdAt, Long routePointId, String articleKind, boolean settlesArticle, Long chatExpenseProposalId,
        Instant updatedAt
) {
    public static ExpenseResponse from(Expense expense) {
        return new ExpenseResponse(
                expense.getId(),
                expense.getTripId(),
                expense.getDay() == null ? null : expense.getDay().getId(),
                expense.getCategory().name(),
                expense.getAmount(),
                expense.getCurrency(),
                expense.getNote(),
                expense.getSource().name(),
                expense.getCreatedAt().toInstant(ZoneOffset.UTC),expense.getRoutePointId(),
                expense.getRoutePointId()==null?null:expense.getArticleKind().name(),
                expense.getRoutePointId()!=null && expense.isSettlesArticle(),expense.getChatExpenseProposalId(),
                expense.getUpdatedAt().toInstant(ZoneOffset.UTC));
    }
}
