package ru.shturmanai.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.response.BudgetOptimizationPreviewResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.BudgetOptimizationService;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/budget/optimization")
public class BudgetOptimizationController {
    private final BudgetOptimizationService service;
    public BudgetOptimizationController(BudgetOptimizationService service) { this.service=service; }
    public record PreviewRequest(@NotNull @PositiveOrZero Long expectedRouteVersion,@Min(1) @Max(10) Integer maxSkips) {}
    public record DecisionRequest(@NotNull @PositiveOrZero Long expectedRouteVersion,
                                  @NotBlank @Pattern(regexp="[a-f0-9]{64}") String expectedBudgetRevision) {}

    @GetMapping("/preview")
    public BudgetOptimizationPreviewResponse find(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId) {
        return service.find(auth.id(),tripId);
    }
    @PostMapping("/preview")
    public BudgetOptimizationPreviewResponse preview(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
                                                      @Valid @RequestBody PreviewRequest request) {
        return service.preview(auth.id(),tripId,request.expectedRouteVersion(),request.maxSkips());
    }
    @PostMapping("/{previewId}/confirm")
    public BudgetOptimizationPreviewResponse confirm(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @PathVariable UUID previewId,@Valid @RequestBody DecisionRequest request) {
        return service.confirm(auth.id(),tripId,previewId,request.expectedRouteVersion(),request.expectedBudgetRevision());
    }
    @PostMapping("/{previewId}/reject")
    public BudgetOptimizationPreviewResponse reject(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @PathVariable UUID previewId,@Valid @RequestBody DecisionRequest request) {
        return service.reject(auth.id(),tripId,previewId,request.expectedRouteVersion(),request.expectedBudgetRevision());
    }
}
