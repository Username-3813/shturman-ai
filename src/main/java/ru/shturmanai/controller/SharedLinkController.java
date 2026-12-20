package ru.shturmanai.controller;

import ru.shturmanai.dto.request.CreateShareLinkRequest;
import ru.shturmanai.dto.response.GuestTripResponse;
import ru.shturmanai.dto.response.ShareLinkResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.SharedLinkService;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Share", description = "Ссылки для просмотра маршрута гостем")
public class SharedLinkController {

    private final SharedLinkService sharedLinkService;

    public SharedLinkController(SharedLinkService sharedLinkService) {
        this.sharedLinkService = sharedLinkService;
    }

    @PostMapping("/trips/{tripId}/share-links")
    @Operation(summary = "Создание ссылки для гостя",
            description = "Только владелец. Права гостя только на просмотр. Срок необязателен, максимум 365 дней")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Ссылка создана"),
            @ApiResponse(responseCode = "400", description = "Некорректный срок"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<ShareLinkResponse> create(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @Valid @RequestBody(required = false) CreateShareLinkRequest request) {
        Integer days = request == null ? null : request.expiresInDays();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(sharedLinkService.create(authUser.id(), tripId, days));
    }

    @DeleteMapping("/trips/{tripId}/share-links/{linkId}")
    @Operation(summary = "Отзыв ссылки", description = "Только владелец. После отзыва ссылка отвечает 404")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Ссылка отозвана"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка или ссылка не найдены")
    })
    public ResponseEntity<Void> revoke(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long linkId) {
        sharedLinkService.revoke(authUser.id(), tripId, linkId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/share/{token}")
    @Operation(summary = "Маршрут для гостя",
            description = "Публичный эндпоинт без авторизации. Возвращает безопасное представление: без данных "
                    + "владельца, чата и предложений транспорта. Просроченная или отозванная ссылка дает 404")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Маршрут"),
            @ApiResponse(responseCode = "404", description = "Ссылка не найдена или больше не действует")
    })
    public ResponseEntity<GuestTripResponse> guestView(@PathVariable String token) {
        return ResponseEntity.ok(sharedLinkService.guestView(token));
    }
}