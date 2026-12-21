package ru.shturmanai.service;

import ru.shturmanai.dto.request.LoginRequest;
import ru.shturmanai.dto.request.RegisterRequest;
import ru.shturmanai.entity.User;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.UnauthorizedException;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.security.JwtService;
import ru.shturmanai.service.auth.AuthSecurityLock;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.time.LocalDateTime;

@Service
public class AuthService {

    private static final String BAD_CREDENTIALS = "Неверный email или пароль";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;

    private final AuthSecurityLock authLock;
    private final RateLimitService rateLimits;

    public AuthService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       RefreshTokenService refreshTokenService, AuthSecurityLock authLock, RateLimitService rateLimits) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.authLock = authLock;
        this.rateLimits = rateLimits;
    }

    @Transactional
    public AuthResult register(RegisterRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BadRequestException("Пароль не должен быть длиннее 72 байт");
        }

        String passwordHash = passwordEncoder.encode(request.password());
        authLock.acquire();
        rateLimits.requireRegistrationEnabled();
        rateLimits.consumeCaptcha(request.captchaToken(), "REGISTER");
        String email = normalizeEmail(request.email());
        if (userRepository.existsByEmail(email)) {
            throw new ConflictException("Пользователь с таким email уже существует");
        }

        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordHash);
        user.setFullName(request.fullName().trim());
        userRepository.save(user);
        return issueTokens(user);
    }

    @Transactional
    public AuthResult login(LoginRequest request) {
        User user = userRepository.findByEmailForAuthUpdate(normalizeEmail(request.email()))
                .orElseThrow(() -> new UnauthorizedException(BAD_CREDENTIALS));

        boolean tooLong = request.password().getBytes(StandardCharsets.UTF_8).length > 72;
        if (tooLong || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException(BAD_CREDENTIALS);
        }
        return issueTokens(user);
    }

    public AuthResult refresh(String refreshToken) {
        // rotate фиксирует отзыв семейства до возврата ошибки.
        var session = refreshTokenService.rotate(refreshToken)
                .orElseThrow(() -> new UnauthorizedException("Недействительный refresh-токен"));
        return response(session.user(), session.issued());
    }

    @Transactional
    public void logout(String refreshToken) {
        refreshTokenService.revoke(refreshToken);
    }

    @Transactional
    public void logoutAll(Long userId) {
        User user = userRepository.findByIdForAuthUpdate(userId)
                .orElseThrow(() -> new UnauthorizedException("Аккаунт недоступен"));
        user.invalidateSessions();
        refreshTokenService.revokeAllForUser(userId);
    }

    /** Internal result, never serialized by the controller. */
    public record AuthResult(String accessToken, String refreshToken, long expiresIn, LocalDateTime refreshExpiresAt) {
        @Override public String toString() { return "AuthResult[credentials=redacted]"; }
    }

    private AuthResult issueTokens(User user) {
        return response(user, refreshTokenService.create(user));
    }

    private AuthResult response(User user, RefreshTokenService.IssuedSession issued) {
        return new AuthResult(
                jwtService.generateAccessToken(user, issued.familyId()),
                issued.rawToken(),
                jwtService.getAccessTtlSeconds(),
                issued.expiresAt());
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}