package ru.shturmanai.service.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.service.AuditService;
import ru.shturmanai.service.RateLimitService;
import ru.shturmanai.service.RefreshTokenService;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;

@Service
public class PasswordResetStore {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final AuthSecurityLock lock;
    private final RateLimitService limits;
    private final PasswordEncoder passwords;
    private final RefreshTokenService sessions;
    private final AuditService audit;

    public PasswordResetStore(JdbcTemplate jdbc, UserRepository users, AuthSecurityLock lock, RateLimitService limits,
                              PasswordEncoder passwords, RefreshTokenService sessions, AuditService audit) {
        this.jdbc = jdbc;
        this.users = users;
        this.lock = lock;
        this.limits = limits;
        this.passwords = passwords;
        this.sessions = sessions;
        this.audit = audit;
    }

    public record Prepared(String email, String token) {}

    /** Общие лимиты почты резервируются даже для неизвестного адреса, чтобы не раскрыть существование аккаунта. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Prepared prepare(String email, String captchaToken, String ip) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        lock.acquire();
        limits.consumeCaptcha(captchaToken, CaptchaAction.PASSWORD_RESET.name());
        limits.reserveMail(ip, normalized);
        var user = users.findByEmailForAuthUpdate(normalized).orElse(null);
        if (user == null || user.getEmailVerifiedAt() == null) return null;
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("""
                INSERT INTO password_resets(user_id,token_hash,auth_version,created_at,expires_at)
                VALUES (?,?,?,clock_timestamp(),clock_timestamp()+interval '30 minutes')
                ON CONFLICT(user_id) DO UPDATE SET token_hash=excluded.token_hash,auth_version=excluded.auth_version,
                created_at=excluded.created_at,expires_at=excluded.expires_at
                """, user.getId(), AuthHashes.token(raw), user.getAuthVersion());
        return new Prepared(normalized, raw);
    }

    /** Одноразовое подтверждение, новый пароль и отзыв сессий атомарны. */
    @Transactional
    public void confirm(String raw, String newPassword) {
        if (newPassword == null || newPassword.length() < 8 || newPassword.getBytes(StandardCharsets.UTF_8).length > 72
                || !newPassword.matches("^(?=.*\\p{L})(?=.*\\d).+$"))
            throw new BadRequestException("Пароль должен содержать от 8 символов, букву и цифру, не более 72 байт");
        if (raw == null || !raw.matches("[A-Za-z0-9_-]{43}")) throw invalid();
        String hash = AuthHashes.token(raw);
        Long owner = jdbc.query("SELECT user_id FROM password_resets WHERE token_hash=?",
                rs -> rs.next() ? rs.getLong(1) : null, hash);
        if (owner == null) throw invalid();
        // Такой же порядок, как при входе/ротации, обновлении профиля и выходе со всех устройств.
        var user = users.findByIdForAuthUpdate(owner).orElseThrow(PasswordResetStore::invalid);
        if (user.getEmailVerifiedAt() == null) throw invalid();
        int consumed = jdbc.update("""
                DELETE FROM password_resets WHERE user_id=? AND token_hash=?
                    AND auth_version=? AND expires_at>clock_timestamp()
                """, owner, hash, user.getAuthVersion());
        if (consumed != 1) throw invalid();
        user.setPasswordHash(passwords.encode(newPassword));
        user.invalidateSessions();
        sessions.revokeAllForUser(owner);
        audit.recordSystem("PASSWORD_RESET_COMPLETED", "USER", owner, Map.of());
    }

    private static BadRequestException invalid() {
        return new BadRequestException("Ссылка восстановления недействительна или устарела");
    }
}
