package ru.shturmanai.dto.response;

import ru.shturmanai.entity.BudgetCategory;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** Неизменяемые данные для подтверждения и устойчивый результат операции. */
public record ChatExpenseProposalResponse(Long id,Long tripId,Long userMessageId,Long assistantMessageId,
        BigDecimal amount,BudgetCategory category,String currency,Long dayPlanId,LocalDate dayDate,String note,
        String status,Instant createdAt,Instant expiresAt,Instant handledAt,Long appliedExpenseId) {}
