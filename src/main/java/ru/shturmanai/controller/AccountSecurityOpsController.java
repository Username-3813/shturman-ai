package ru.shturmanai.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.auth.AccountRiskService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/ops/accounts")
public class AccountSecurityOpsController {
    private final AccountRiskService risks;
    public AccountSecurityOpsController(AccountRiskService risks) { this.risks = risks; }

    @GetMapping("/restrictions")
    public List<Map<String,Object>> restrictions(@RequestParam(defaultValue="100") int limit) {
        return risks.activeRestrictions(limit);
    }

    @PutMapping("/{userId}/restriction")
    public void change(@AuthenticationPrincipal AuthUser operator, @PathVariable long userId,
                       @RequestBody Restriction request) {
        risks.setRestriction(userId, operator.id(), request.state(), request.durationSeconds(), request.reason());
    }

    public record Restriction(String state, Long durationSeconds, String reason) {}
}
