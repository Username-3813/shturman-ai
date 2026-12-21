package ru.shturmanai.controller;

import ru.shturmanai.dto.request.LoginRequest;
import ru.shturmanai.dto.request.RefreshTokenRequest;
import ru.shturmanai.dto.request.RegisterRequest;
import ru.shturmanai.dto.response.TokenResponse;
import ru.shturmanai.service.AuthService;
import ru.shturmanai.service.RateLimitService;
import ru.shturmanai.security.ClientIpResolver;
import ru.shturmanai.service.auth.CaptchaService;
import ru.shturmanai.service.auth.CaptchaAction;
import ru.shturmanai.service.auth.EmailVerificationService;
import ru.shturmanai.exception.ExternalServiceException;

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

    private final ClientIpResolver ipResolver;
    private final CaptchaService captcha;
    private final EmailVerificationService email;

    public AuthController(AuthService authService, RateLimitService rateLimitService, ClientIpResolver ipResolver,
                          CaptchaService captcha, EmailVerificationService email) {
        this.authService = authService;
        this.rateLimitService = rateLimitService;
        this.ipResolver = ipResolver;
        this.captcha = captcha;
        this.email = email;
    }

    @PostMapping("/register")
    @Operation(summary = "Регистрация",
            description = "Проверяет CAPTCHA и создаёт неподтверждённый аккаунт. Затем требуется подтверждение email")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Пользователь создан"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные запроса"),
            @ApiResponse(responseCode = "409", description = "Email уже занят")
    })
    public ResponseEntity<TokenResponse> register(@Valid @RequestBody RegisterRequest request,
                                              HttpServletRequest httpRequest) {
        String ip = ipResolver.resolve(httpRequest);
        rateLimitService.checkRegister(ip);
        rateLimitService.requireRegistrationEnabled();
        if (!email.ready()) throw new ExternalServiceException("Регистрация временно закрыта");
        captcha.verify(CaptchaAction.REGISTER, request.captchaToken(), ip);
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
    rateLimitService.checkLogin(ipResolver.resolve(httpRequest), request.email());
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Обновление токенов",
            description = "Принимает refresh-токен, отзывает его и возвращает новую пару")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Новая пара токенов"),
            @ApiResponse(responseCode = "401", description = "Refresh-токен недействителен")
    })
    public ResponseEntity<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest request, HttpServletRequest httpRequest) {
        rateLimitService.checkRefresh(ipResolver.resolve(httpRequest));
        return ResponseEntity.ok(authService.refresh(request.refreshToken()));
    }

    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(
            @org.springframework.security.core.annotation.AuthenticationPrincipal ru.shturmanai.security.AuthUser user) {
        authService.logoutAll(user.id());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout")
    @Operation(summary = "Выход", description = "Отзывает семейство refresh-токенов")
    @ApiResponse(responseCode = "204", description = "Токен отозван")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshTokenRequest request) {
        authService.logout(request.refreshToken());
        return ResponseEntity.noContent().build();
    }
}