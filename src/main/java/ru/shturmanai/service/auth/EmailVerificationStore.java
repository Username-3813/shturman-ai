package ru.shturmanai.service.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.service.RateLimitService;

import java.security.SecureRandom;
import java.util.Base64;

@Service
public class EmailVerificationStore {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final AuthSecurityLock lock;
    private final RateLimitService limits;

    public EmailVerificationStore(JdbcTemplate jdbc, AuthSecurityLock lock, RateLimitService limits) {
        this.jdbc = jdbc;
        this.lock = lock;
        this.limits = limits;
    }

    public record Prepared(String email, String token) {}

    /** Токен и лимиты фиксируются до SMTP, в строке БД хранится только хеш. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Prepared prepare(long userId, String ip) {
        lock.acquire();
        var rows = jdbc.queryForList("SELECT email,email_verified_at FROM users WHERE id=?", userId);
        if (rows.isEmpty()) throw new NotFoundException("Пользователь не найден");
        var row = rows.getFirst();
        if (row.get("email_verified_at") != null) return null;
        String email = (String) row.get("email");
        limits.reserveMail(ip, email);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("""
                INSERT INTO email_verifications(user_id,token_hash,created_at,expires_at)
                VALUES (?,?,clock_timestamp(),clock_timestamp()+interval '30 minutes')
                ON CONFLICT(user_id) DO UPDATE SET token_hash=excluded.token_hash,
                created_at=excluded.created_at,expires_at=excluded.expires_at
                """, userId, AuthHashes.token(raw));
        return new Prepared(email, raw);
    }

    @Transactional
    public void verify(long userId, String token) {
        lock.acquire();
        int consumed = jdbc.update("""
                DELETE FROM email_verifications
                WHERE user_id=? AND token_hash=? AND expires_at>clock_timestamp()
                """, userId, AuthHashes.token(token));
        if (consumed != 1) throw new BadRequestException("Код подтверждения неверен или устарел");
        int updated = jdbc.update("""
                UPDATE users SET email_verified_at=clock_timestamp() AT TIME ZONE 'UTC',
                updated_at=clock_timestamp() AT TIME ZONE 'UTC'
                WHERE id=? AND email_verified_at IS NULL
                """, userId);
        if (updated != 1) throw new BadRequestException("Код подтверждения неверен или устарел");
    }
}
