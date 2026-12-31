package ru.shturmanai.controller;

import ru.shturmanai.dto.response.BudgetResponse;
import ru.shturmanai.dto.response.ExpenseResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.BudgetService;
import ru.shturmanai.service.BudgetService.ExpenseRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import ru.shturmanai.service.IdempotencyService;
import ru.shturmanai.entity.BudgetCategory;
import ru.shturmanai.entity.BudgetArticleKind;
import ru.shturmanai.dto.request.UpdatePriceRequest;
import java.math.BigDecimal;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Бюджет поездки по ТЗ 5.0 (0.5): просмотр — владельцу и участникам,
 * пересчёт, подтверждение ORANGE и фактические расходы — только владельцу.
 */
@RestController
@RequestMapping("/api/v1/trips/{tripId}")
@Tag(name = "Budget", description = "Бюджет с порогами 0.5 и фактические расходы")
public class BudgetController {

    private final BudgetService budgetService;

    private final IdempotencyService idem;
    public BudgetController(BudgetService budgetService,IdempotencyService idem) {
        this.budgetService = budgetService;this.idem=idem;
    }

    @GetMapping("/budget")
    @Operation(summary = "Бюджет поездки",
            description = "Пороги 90/100/110% (GREEN/YELLOW/ORANGE/RED), известные и неизвестные статьи, "
                    + "факт, прогноз и остаток. Доступно владельцу и участникам")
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

    @PostMapping("/budget/recalculate")
    @Operation(summary = "Принудительный пересчёт бюджета", description = "Только владелец (0.7)")
    public ResponseEntity<BudgetResponse> recalculate(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(budgetService.recalculate(authUser.id(), tripId));
    }

    @PostMapping("/budget/confirm")
    @Operation(summary = "Подтверждение превышения (ORANGE)",
            description = "Владелец подтверждает превышение до 10% (ТЗ 0.5, V5-05). "
                    + "При RED подтверждение не проходит")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Состояние бюджета после подтверждения"),
            @ApiResponse(responseCode = "400", description = "Превышение более 10% — подтверждение невозможно"),
            @ApiResponse(responseCode = "403", description = "Только владелец")
    })
    public ResponseEntity<BudgetResponse> confirm(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,@RequestBody ConfirmRequest request) {
        return ResponseEntity.ok(budgetService.confirm(authUser.id(), tripId,request.expectedBudgetRevision()));
    }

    public record ConfirmRequest(String expectedBudgetRevision) {}
    public record LimitRequest(Long expectedRouteVersion,BigDecimal amount) {}

    @PutMapping("/budget/limits/{category}")
    public BudgetResponse limit(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @PathVariable BudgetCategory category,@RequestBody LimitRequest request) {
        return budgetService.setLimit(auth.id(),tripId,category,request.expectedRouteVersion(),request.amount());
    }

    @PutMapping("/budget/points/{pointId}/{kind}/price")
    public BudgetResponse price(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @PathVariable Long pointId,@PathVariable BudgetArticleKind kind,@RequestBody UpdatePriceRequest request) {
        return budgetService.setPrice(auth.id(),tripId,pointId,kind,request);
    }

    // ------------------------------------------------------------------
    // Фактические расходы (0.5)
    // ------------------------------------------------------------------

    @GetMapping("/expenses")
    @Operation(summary = "Список фактических расходов",
            description = "Владелец и участники видят фактические расходы (0.7)")
    public ResponseEntity<List<ExpenseResponse>> expenses(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(budgetService.expenses(authUser.id(), tripId));
    }

    @PostMapping("/expenses")
    @Operation(summary = "Добавить фактический расход",
            description = "Только владелец. Сумма, категория и день записываются и пересчитывают бюджет (0.5, ФТ-068)")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Расход записан"),
            @ApiResponse(responseCode = "400", description = "Некорректная сумма или категория"),
            @ApiResponse(responseCode = "403", description = "Только владелец")
    })
    public ResponseEntity<ExpenseResponse> addExpense(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @Valid @RequestBody ExpenseRequest request,
            @RequestHeader(value="Idempotency-Key",required=false) String key) {
        budgetService.assertOwner(authUser.id(),tripId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(idem.execute(authUser.id(),"POST:/trips/expenses",key,
                        new IdempotencyService.TargetRequest(tripId,request),ExpenseResponse.class,201,
                        ()->budgetService.addExpense(authUser.id(),tripId,request,
                                ru.shturmanai.entity.Expense.ExpenseSource.MANUAL)).value());
    }

    @PatchMapping("/expenses/{expenseId}")
    @Operation(summary = "Исправить расход", description = "Только владелец (0.5)")
    public ResponseEntity<ExpenseResponse> updateExpense(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long expenseId,
            @Valid @RequestBody ExpenseRequest request) {
        return ResponseEntity.ok(budgetService.updateExpense(authUser.id(), tripId, expenseId, request));
    }

    @DeleteMapping("/expenses/{expenseId}")
    @Operation(summary = "Удалить расход", description = "Только владелец (0.5)")
    public ResponseEntity<Void> deleteExpense(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long expenseId,
            @org.springframework.web.bind.annotation.RequestParam(required=false) Long expectedRouteVersion,
            @org.springframework.web.bind.annotation.RequestParam(required=false) java.time.Instant expectedUpdatedAt) {
        budgetService.deleteExpense(authUser.id(), tripId, expenseId,expectedRouteVersion,expectedUpdatedAt);
        return ResponseEntity.noContent().build();
    }
}
