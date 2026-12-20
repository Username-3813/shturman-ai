package ru.shturmanai.controller;

import ru.shturmanai.dto.request.LoginRequest;
import ru.shturmanai.dto.request.RefreshTokenRequest;
import ru.shturmanai.dto.request.RegisterRequest;
import ru.shturmanai.dto.response.TokenResponse;
import ru.shturmanai.service.AuthService;
import ru.shturmanai.service.RateLimitService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Регистрация, вход и обновление токенов")
public class AuthController {

    private final AuthService authService;
    private final RateLimitService rateLimitService;

    public AuthController(AuthService authService, RateLimitService rateLimitService) {
        this.authService = authService;
        this.rateLimitService = rateLimitService;
    }

    @PostMapping("/register")
    @Operation(summary = "Регистрация",
            description = "Создает пользователя и сразу возвращает пару токенов")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Пользователь создан"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные запроса"),
            @ApiResponse(responseCode = "409", description = "Email уже занят")
    })
    public ResponseEntity<TokenResponse> register(@Valid @RequestBody RegisterRequest request,
                                              HttpServletRequest httpRequest) {
    rateLimitService.checkRegister(httpRequest.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    @PostMapping("/login")
    @Operation(summary = "Вход", description = "Проверяет email и пароль, возвращает пару токенов")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Успешный вход"),
            @ApiResponse(responseCode = "401", description = "Неверный email или пароль")
    })
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request,
                                           HttpServletRequest httpRequest) {
    rateLimitService.checkLogin(httpRequest.getRemoteAddr());
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Обновление токенов",
            description = "Принимает refresh-токен, отзывает его и возвращает новую пару")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Новая пара токенов"),
            @ApiResponse(responseCode = "401", description = "Refresh-токен недействителен")
    })
    public ResponseEntity<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest request) {
        return ResponseEntity.ok(authService.refresh(request.refreshToken()));
    }

    @PostMapping("/logout")
    @Operation(summary = "Выход", description = "Отзывает refresh-токен")
    @ApiResponse(responseCode = "204", description = "Токен отозван")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshTokenRequest request) {
        authService.logout(request.refreshToken());
        return ResponseEntity.noContent().build();
    }
}