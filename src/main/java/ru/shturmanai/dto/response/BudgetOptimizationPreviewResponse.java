package ru.shturmanai.dto.response;

import ru.shturmanai.service.BudgetOptimizationPlanner;
import java.time.Instant;
import java.util.UUID;

public record BudgetOptimizationPreviewResponse(UUID previewId,Long tripId,long baseRouteVersion,
                                                String budgetRevision,Instant createdAt,Instant expiresAt,
                                                String state,BudgetOptimizationPlanner.Plan plan,Long appliedRouteVersion) {}
