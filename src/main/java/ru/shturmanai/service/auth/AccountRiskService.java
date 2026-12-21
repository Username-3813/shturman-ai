package ru.shturmanai.service.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.exception.AccountAccessException;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.service.AuditService;
import ru.shturmanai.service.SettingsService;
import ru.shturmanai.service.RateLimitService;
import ru.shturmanai.service.provider.ProviderBudgetLock;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Проверка в точке резерва, а не только на HTTP-контроллере. */
@Service
public class AccountRiskService {
    private final JdbcTemplate jdbc;
    private final ProviderBudgetLock lock;
    private final SettingsService settings;
    private final AuditService audit;
    private final RateLimitService rateLimits;

    public AccountRiskService(JdbcTemplate jdbc, ProviderBudgetLock lock, SettingsService settings, AuditService audit, RateLimitService rateLimits) {
        this.jdbc = jdbc;
        this.lock = lock;
        this.settings = settings;
        this.audit = audit;
        this.rateLimits = rateLimits;
    }

    public enum Category { NEW, REGULAR }

    public Category requireEligible(Long userId) {
        var row = jdbc.query("""
                SELECT u.email_verified_at IS NOT NULL AS verified,
                  COALESCE(u.email_verified_at > (clock_timestamp() AT TIME ZONE 'UTC')-interval '24 hours',false) AS is_new,
                  r.state
                FROM users u LEFT JOIN account_restrictions r ON r.user_id=u.id
                  AND (r.expires_at IS NULL OR r.expires_at>clock_timestamp())
                WHERE u.id=?
                """, rs -> {
                    if (!rs.next()) return null;
                    if (!rs.getBoolean("verified")) throw new AccountAccessException("EMAIL_NOT_VERIFIED", "Подтверди электронную почту");
                    if ("BLOCKED".equals(rs.getString("state"))) throw blocked();
                    if ("CHALLENGE_REQUIRED".equals(rs.getString("state"))) throw challenge();
                    return rs.getBoolean("is_new") ? Category.NEW : Category.REGULAR;
                }, userId);
        if (row == null) throw new AccountAccessException("ACCOUNT_NOT_FOUND", "Аккаунт недоступен");
        return row;
    }

    /** Вызывается до создания резерва под ProviderBudgetLock. Причина сохраняется даже при отказе. */
    public void checkNewRisk(Long userId) {
        int max;
        try {
            max = Integer.parseInt(settings.getString("app.auth.new-account-requests-before-check", "100").trim());
            if (max < 1 || max > 10000) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new ExternalServiceException("Не настроены допустимые ограничения новых аккаунтов");
        }
        long attempts = jdbc.queryForObject("""
                SELECT COUNT(*) FROM provider_usage p JOIN users u ON u.id=p.user_id
                WHERE p.user_id=? AND p.created_at >= GREATEST(clock_timestamp()-interval '1 hour',
                    COALESCE(u.last_risk_check_at AT TIME ZONE 'UTC','-infinity'::timestamptz))
                """, Long.class, userId);
        if (attempts >= max) {
            put(userId, "CHALLENGE_REQUIRED", "NEW_ACCOUNT_REQUEST_RATE", 3600L);
            audit.recordSystem("ACCOUNT_RESTRICTION_CREATED", "USER", userId,
                    Map.of("state", "CHALLENGE_REQUIRED", "reason", "NEW_ACCOUNT_REQUEST_RATE", "durationSeconds", 3600));
            throw challenge();
        }
    }

    public UUID challengeId(long userId) {
        var rows = jdbc.queryForList("""
                SELECT restriction_id,state FROM account_restrictions WHERE user_id=?
                AND (expires_at IS NULL OR expires_at>clock_timestamp())
                """, userId);
        if (rows.isEmpty()) throw new BadRequestException("Дополнительная проверка не требуется");
        if (!"CHALLENGE_REQUIRED".equals(rows.getFirst().get("state"))) throw blocked();
        return (UUID) rows.getFirst().get("restriction_id");
    }

    @Transactional
    public void clearAfterCaptcha(long userId, UUID challengeId, String token) {
        lock.acquire();
        rateLimits.consumeCaptcha(token, "RISK_CHECK");
        int updated = jdbc.update("""
                DELETE FROM account_restrictions WHERE user_id=? AND restriction_id=?
                  AND state='CHALLENGE_REQUIRED' AND (expires_at IS NULL OR expires_at>clock_timestamp())
                """, userId, challengeId);
        if (updated != 1) throw new ConflictException("Ограничение изменилось. Обнови состояние аккаунта");
        jdbc.update("UPDATE users SET last_risk_check_at=clock_timestamp() AT TIME ZONE 'UTC' WHERE id=?", userId);
        audit.record(userId, AuditEvent.ActorType.USER, "ACCOUNT_CAPTCHA_PASSED", "USER", userId, Map.of());
    }

    @Transactional
    public void setRestriction(long userId, long operatorId, String state, Long seconds, String reason) {
        if (state == null || !List.of("CLEAR", "BLOCKED", "CHALLENGE_REQUIRED").contains(state)
                || reason == null || reason.isBlank() || reason.length() > 500
                || (seconds != null && (seconds < 60 || seconds > 604800))
                || ("CHALLENGE_REQUIRED".equals(state) && seconds == null)) {
            throw new BadRequestException("Укажи состояние, причину и допустимый срок ограничения");
        }
        lock.acquire();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=?)", Boolean.class, userId)))
            throw new NotFoundException("Пользователь не найден");
        var old = jdbc.queryForList("SELECT state FROM account_restrictions WHERE user_id=?", userId);
        String previous = old.isEmpty() ? "CLEAR" : String.valueOf(old.getFirst().get("state"));
        if ("CLEAR".equals(state)) {
            jdbc.update("DELETE FROM account_restrictions WHERE user_id=?", userId);
            jdbc.update("UPDATE users SET last_risk_check_at=clock_timestamp() AT TIME ZONE 'UTC' WHERE id=?", userId);
        } else put(userId, state, reason, seconds);
        audit.record(operatorId, AuditEvent.ActorType.OPS, "ACCOUNT_RESTRICTION_CHANGED", "USER", userId,
                Map.of("previous", previous, "state", state, "reason", reason,
                        "durationSeconds", seconds == null ? 0L : seconds));
    }

    private void put(long userId, String state, String reason, Long seconds) {
        jdbc.update("""
                INSERT INTO account_restrictions(user_id,restriction_id,state,reason,expires_at,created_at)
                VALUES (?,?,?,?,CASE WHEN CAST(? AS BIGINT) IS NULL THEN NULL
                    ELSE clock_timestamp()+CAST(? AS BIGINT)*interval '1 second' END,clock_timestamp())
                ON CONFLICT(user_id) DO UPDATE SET restriction_id=excluded.restriction_id,state=excluded.state,
                    reason=excluded.reason,expires_at=excluded.expires_at,created_at=excluded.created_at
                """, userId, UUID.randomUUID(), state, reason, seconds, seconds);
    }

    public List<Map<String,Object>> activeRestrictions(int limit) {
        return jdbc.queryForList("""
                SELECT user_id,state,reason,expires_at,created_at FROM account_restrictions
                WHERE expires_at IS NULL OR expires_at>clock_timestamp()
                ORDER BY created_at DESC LIMIT ?
                """, Math.min(200, Math.max(1, limit)));
    }

    private static AccountAccessException blocked() {
        return new AccountAccessException("ACCOUNT_RESTRICTED", "Расходные операции временно ограничены");
    }
    private static AccountAccessException challenge() {
        return new AccountAccessException("CAPTCHA_REQUIRED", "Пройди дополнительную проверку CAPTCHA");
    }
}
