package ru.shturmanai.controller;

import ru.shturmanai.dto.request.SendChatMessageRequest;
import ru.shturmanai.dto.response.ChatExchangeResponse;
import ru.shturmanai.dto.response.ChatExpenseProposalResponse;
import ru.shturmanai.service.ChatExpenseProposalService;
import ru.shturmanai.dto.response.ChatMessageResponse;
import ru.shturmanai.dto.response.PageResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.ChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/chat/messages")
@Tag(name = "Chat", description = "Чат с AI-ассистентом")
public class ChatController {

    private final ChatService chatService;

    private final ChatExpenseProposalService expenseProposals;

    public ChatController(ChatService chatService,ChatExpenseProposalService expenseProposals) {
        this.chatService = chatService;
        this.expenseProposals=expenseProposals;
    }

    public record ExpenseDecision(Long expectedProposalId) {}

    @GetMapping("/expenses/{messageId}")
    @Operation(summary="Показать актуальное предложение фактического расхода")
    public ChatExpenseProposalResponse expense(@AuthenticationPrincipal AuthUser auth,
            @PathVariable Long tripId,@PathVariable Long messageId) {
        return expenseProposals.get(auth.id(),tripId,messageId);
    }

    @PostMapping("/expenses/{messageId}/confirm")
    @Operation(summary="Подтвердить расход из чата",description="Только владелец, повтор возвращает тот же результат")
    public ChatExpenseProposalResponse confirmExpense(@AuthenticationPrincipal AuthUser auth,
            @PathVariable Long tripId,@PathVariable Long messageId,@RequestBody ExpenseDecision request) {
        return expenseProposals.confirm(auth.id(),tripId,messageId,request.expectedProposalId());
    }

    @PostMapping("/expenses/{messageId}/reject")
    @Operation(summary="Отклонить расход из чата")
    public ChatExpenseProposalResponse rejectExpense(@AuthenticationPrincipal AuthUser auth,
            @PathVariable Long tripId,@PathVariable Long messageId,@RequestBody ExpenseDecision request) {
        return expenseProposals.reject(auth.id(),tripId,messageId,request.expectedProposalId());
    }

    @GetMapping
    @Operation(summary = "История чата", description = "Сообщения от старых к новым, постранично")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Страница сообщений"),
            @ApiResponse(responseCode = "400", description = "Некорректные параметры страницы"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<PageResponse<ChatMessageResponse>> history(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @Parameter(description = "Номер страницы, начиная с 0") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Размер страницы, от 1 до 100") @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(PageResponse.from(
                chatService.history(authUser.id(), tripId, page, size), chatService::toResponse));
    }

    @PostMapping
    @Operation(summary = "Отправка сообщения ассистенту",
            description = "Сохраняет сообщение, получает ответ AI и формирует предложения. Изменения и расходы требуют отдельного подтверждения. "
                    + "Ответ синхронный. Если AI не ответил, сообщение пользователя остается в истории")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Пара сообщений"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка или день не найдены"),
            @ApiResponse(responseCode = "422", description = "Статус поездки не позволяет менять маршрут"),
            @ApiResponse(responseCode = "503", description = "AI недоступен или не ответил вовремя")
    })
    public ResponseEntity<ChatExchangeResponse> send(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @Parameter(description = "Ключ идемпотентности (UUID), обязателен (НФТ-017)")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SendChatMessageRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(chatService.send(authUser.id(), tripId, request, idempotencyKey));
    }

    @PostMapping("/proposals/{messageId}/apply")
    @Operation(summary = "Применение предложения ИИ",
            description = "Только владелец. Применяет изменение маршрута при совпадении версии (ТЗ 0.6, КА-033). "
                    + "При устаревшей версии вернётся 409 ROUTE_CHANGED, маршрут не изменится")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Предложение применено"),
            @ApiResponse(responseCode = "400", description = "В сообщении нет предложения"),
            @ApiResponse(responseCode = "403", description = "Доступно только владельцу"),
            @ApiResponse(responseCode = "404", description = "Сообщение не найдено"),
            @ApiResponse(responseCode = "409", description = "Версия маршрута изменилась (ROUTE_CHANGED)")
    })
    public ResponseEntity<java.util.Map<String, Object>> applyProposal(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long messageId,
            @RequestBody(required = false) ApplyProposalRequest request) {
        java.util.Map<String, Object> result = chatService.applyProposal(
                authUser.id(), tripId, messageId,
                request == null ? null : request.expectedRouteVersion());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/proposals/{messageId}/reject")
    @Operation(summary = "Отклонение предложения ИИ",
            description = "Только владелец. Маршрут остаётся без изменений (ТЗ 0.6)")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Предложение отклонено"),
            @ApiResponse(responseCode = "400", description = "В сообщении нет предложения"),
            @ApiResponse(responseCode = "403", description = "Доступно только владельцу")
    })
    public ResponseEntity<Void> rejectProposal(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long messageId) {
        chatService.rejectProposal(authUser.id(), tripId, messageId);
        return ResponseEntity.noContent().build();
    }

    @Schema(description = "Подтверждение предложения ИИ с ожидаемой версией маршрута")
    public record ApplyProposalRequest(
            @Schema(description = "Ожидаемая версия маршрута (КА-033)")
            Long expectedRouteVersion
    ) {
    }
}