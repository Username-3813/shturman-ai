package ru.shturmanai.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.request.LoginRequest;
import ru.shturmanai.dto.request.RegisterRequest;
import ru.shturmanai.dto.response.TokenResponse;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.UnauthorizedException;
import ru.shturmanai.security.AuthCookies;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.security.ClientIpResolver;
import ru.shturmanai.service.AuthService;
import ru.shturmanai.service.RateLimitService;
import ru.shturmanai.service.SessionService;
import ru.shturmanai.service.auth.CaptchaAction;
import ru.shturmanai.service.auth.CaptchaService;
import ru.shturmanai.service.auth.EmailVerificationService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth", description = "Регистрация, вход, cookie refresh, CSRF и управление сессиями")
public class AuthController {
    private final AuthService authService;
    private final RateLimitService rateLimitService;
    private final ClientIpResolver ipResolver;
    private final CaptchaService captcha;
    private final EmailVerificationService email;
    private final AuthCookies cookies;
    private final SessionService sessions;

    public AuthController(AuthService authService, RateLimitService rateLimitService, ClientIpResolver ipResolver,
                          CaptchaService captcha, EmailVerificationService email, AuthCookies cookies, SessionService sessions) {
        this.authService = authService;
        this.rateLimitService = rateLimitService;
        this.ipResolver = ipResolver;
        this.captcha = captcha;
        this.email = email;
        this.cookies = cookies;
        this.sessions = sessions;
    }

    @GetMapping("/csrf")
    @Operation(summary = "Получить CSRF-токен для X-CSRF-TOKEN")
    public ResponseEntity<Map<String,String>> csrf(HttpServletRequest request) {
        CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("headerName", token.getHeaderName(), "token", token.getToken()));
    }

    @PostMapping("/register")
    @Operation(summary = "Регистрация с CAPTCHA и CSRF")
    public ResponseEntity<TokenResponse> register(@Valid @RequestBody RegisterRequest request,
                                                  HttpServletRequest httpRequest, HttpServletResponse response) {
        String ip = ipResolver.resolve(httpRequest);
        rateLimitService.checkRegister(ip);
        rateLimitService.requireRegistrationEnabled();
        if (!email.ready()) throw new ExternalServiceException("Регистрация временно закрыта");
        captcha.verify(CaptchaAction.REGISTER, request.captchaToken(), ip);
        var result = authService.register(request);
        return newLogin(result, httpRequest, response, HttpStatus.CREATED);
    }

    @PostMapping("/login")
    @Operation(summary = "Вход: access в JSON, refresh в HttpOnly cookie")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request,
                                               HttpServletRequest httpRequest, HttpServletResponse response) {
        rateLimitService.checkLogin(ipResolver.resolve(httpRequest), request.email());
        return newLogin(authService.login(request), httpRequest, response, HttpStatus.OK);
    }

    private ResponseEntity<TokenResponse> newLogin(AuthService.AuthResult result, HttpServletRequest request,
                                                    HttpServletResponse response, HttpStatus status) {
        // Do not change the previous browser session if credentials were invalid.
        String previous = cookies.readRefresh(request);
        if (previous != null) authService.logout(previous);
        return issue(result, response, status);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Ротация refresh cookie, без JSON-токена")
    public ResponseEntity<TokenResponse> refresh(HttpServletRequest request, HttpServletResponse response) {
        String raw = cookies.readRefresh(request);
        // Guest bootstrap with no cookie is inexpensive and does not consume the shared IP refresh window.
        if (raw == null) {
            cookies.clear(response);
            throw new UnauthorizedException("Требуется вход");
        }
        rateLimitService.checkRefresh(ipResolver.resolve(request));
        try {
            return issue(authService.refresh(raw), response, HttpStatus.OK);
        } catch (UnauthorizedException e) {
            cookies.clear(response);
            throw e;
        }
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Выход и очистка refresh cookie")
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        authService.logout(cookies.readRefresh(request));
        cookies.clear(response);
    }

    @PostMapping("/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Выход со всех устройств")
    public void logoutAll(@AuthenticationPrincipal AuthUser user, HttpServletResponse response) {
        authService.logoutAll(user.id());
        cookies.clear(response);
    }

    @GetMapping("/sessions")
    @Operation(summary = "Список собственных активных сессий")
    public ResponseEntity<List<SessionService.SessionInfo>> sessions(@AuthenticationPrincipal AuthUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.list(user.id(), user.familyId()));
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Отозвать собственное семейство сессии")
    public void revoke(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id, HttpServletResponse response) {
        sessions.revoke(user.id(), id);
        if (id.equals(user.familyId())) cookies.clear(response);
    }

    private ResponseEntity<TokenResponse> issue(AuthService.AuthResult result, HttpServletResponse response, HttpStatus status) {
        cookies.issue(response, result.refreshToken(), result.refreshExpiresAt());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(new TokenResponse(result.accessToken(), "Bearer", result.expiresIn()));
    }
}
