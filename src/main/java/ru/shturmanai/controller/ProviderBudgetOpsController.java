package ru.shturmanai.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.provider.ProviderBudgetService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Доступ только через существующий контур OPS. */
@RestController
@RequestMapping("/api/v1/ops/provider-budget")
public class ProviderBudgetOpsController {
    private final ProviderBudgetService budget;
    public ProviderBudgetOpsController(ProviderBudgetService budget) { this.budget = budget; }

    @GetMapping
    public Map<String,Object> summary() { return budget.summary(); }

    @GetMapping("/calls")
    public List<Map<String,Object>> calls(@RequestParam(defaultValue = "100") int limit,
                                         @RequestParam(defaultValue = "0") int offset) {
        return budget.calls(limit, offset);
    }

    @PostMapping("/calls/{id}/reconcile")
    public void reconcile(@AuthenticationPrincipal AuthUser operator, @PathVariable UUID id,
                          @RequestBody Reconciliation request) {
        budget.reconcile(id, request.actualKopecks(), request.reason(), operator.id());
    }

    public record Reconciliation(Long actualKopecks, String reason) {}
}
