package ru.shturmanai.controller;

import ru.shturmanai.dto.request.SendChatMessageRequest;
import ru.shturmanai.dto.response.ChatExchangeResponse;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/chat/messages")
@Tag(name = "Chat", description = "Чат с AI-ассистентом")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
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
            description = "Сохраняет сообщение, получает ответ AI и применяет изменения маршрута, если AI их предложил. "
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
            @Valid @RequestBody SendChatMessageRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(chatService.send(authUser.id(), tripId, request));
    }
}