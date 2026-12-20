package ru.shturmanai.controller;

import ru.shturmanai.dto.response.BudgetResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.BudgetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/budget")
@Tag(name = "Budget", description = "Бюджет поездки")
public class BudgetController {

    private final BudgetService budgetService;

    public BudgetController(BudgetService budgetService) {
        this.budgetService = budgetService;
    }

    @GetMapping
    @Operation(summary = "Бюджет поездки",
            description = "Возвращает последний снимок расчета. Если снимка нет, считает и сохраняет")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Бюджет"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<BudgetResponse> get(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(budgetService.get(authUser.id(), tripId));
    }

    @PostMapping("/recalculate")
    @Operation(summary = "Принудительный пересчет бюджета",
            description = "Всегда создает новый снимок, даже если числа не изменились")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Новый снимок бюджета"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<BudgetResponse> recalculate(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(budgetService.recalculate(authUser.id(), tripId));
    }
}