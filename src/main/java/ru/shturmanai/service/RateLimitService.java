package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.TooManyRequestsException;
import ru.shturmanai.service.auth.AuthHashes;
import ru.shturmanai.service.auth.AuthSecurityLock;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

/** Общие скользящие окна PostgreSQL; отказ транзакции не разрешает обращение. */
@Service
public class RateLimitService {
    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final AuthHashes hashes;
    private final AuthSecurityLock lock;

    public RateLimitService(JdbcTemplate jdbc, SettingsService settings, AuthHashes hashes, AuthSecurityLock lock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.hashes = hashes;
        this.lock = lock;
    }

    private record Rule(String metric, String subject, OffsetDateTime start, OffsetDateTime reset, int limit) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void checkLogin(String ip, String email) {
        lock.acquire();
        var now = now();
        var identifier = hashes.subject("email", email.trim().toLowerCase(Locale.ROOT));
        int max = positive("app.rate-limit.login-per-minute", 5);
        consume(now, List.of(sliding("LOGIN_IP", hashes.subject("ip", ip), now, 60, max),
                sliding("LOGIN_EMAIL", identifier, now, 60, max)));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void checkRegister(String ip) {
        lock.acquire();
        var now = now();
        var subject = hashes.subject("ip", ip);
        consume(now, List.of(sliding("REGISTER_IP_MIN", subject, now, 60, positive("app.rate-limit.register-per-minute", 3)),
                sliding("REGISTER_IP_HOUR", subject, now, 3600, positive("app.rate-limit.register-per-hour", 5))));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void checkRefresh(String ip) {
        lock.acquire();
        var now = now();
        consume(now, List.of(sliding("REFRESH_IP", hashes.subject("ip", ip), now, 60,
                positive("app.rate-limit.refresh-per-minute", 30))));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void checkVerify(String ip, long userId) {
        lock.acquire();
        var now = now();
        consume(now, List.of(sliding("VERIFY_IP", hashes.subject("ip", ip), now, 60, 10),
                sliding("VERIFY_USER", hashes.subject("user", Long.toString(userId)), now, 3600, 10)));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void checkAccountDeletion(String ip, long userId) {
        lock.acquire();
        var now = now();
        consume(now,List.of(sliding("DELETE_ACCOUNT_IP", hashes.subject("ip", ip), now, 3600, 10),
                sliding("DELETE_ACCOUNT_USER", hashes.subject("user", Long.toString(userId)), now, 3600, 5)));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void checkPasswordResetRequest(String ip, String email) {
        lock.acquire();
        var now = now();
        consume(now, List.of(sliding("RESET_IP", hashes.subject("ip", ip), now, 3600, 10),
                sliding("RESET_EMAIL", hashes.subject("email", email.trim().toLowerCase(Locale.ROOT)), now, 3600, 3)));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void checkPasswordResetConfirm(String ip, String token) {
        lock.acquire();
        var now = now();
        consume(now, List.of(sliding("RESET_CONFIRM_IP", hashes.subject("ip", ip), now, 60, 10),
                sliding("RESET_CONFIRM_TOKEN", hashes.subject("reset-token", token), now, 3600, 5)));
    }

    /** Вызывается в той же транзакции, что создание токена письма. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveMail(String ip, String email) {
        lock.acquire();
        var now = now();
        var subject = hashes.subject("email", email.trim().toLowerCase(Locale.ROOT));
        consume(now, List.of(
                sliding("MAIL_EMAIL_COOLDOWN", subject, now, 60, 1),
                sliding("MAIL_EMAIL", subject, now, 3600, positive("app.rate-limit.mail-per-address-hour", 3)),
                sliding("MAIL_IP", hashes.subject("ip", ip), now, 3600, positive("app.rate-limit.mail-per-ip-hour", 10)),
                daily("MAIL_GLOBAL_DAY", now, positive("app.auth.mail.day-limit", 0)),
                monthly("MAIL_GLOBAL_MONTH", now, positive("app.auth.mail.month-limit", 0))));
    }

    /** Резерв проверки CAPTCHA до внешнего запроса. Повтор токена запрещён даже после таймаута. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserveCaptcha(String token, String action) {
        lock.acquire();
        if ("REGISTER".equals(action)) requireRegistrationEnabled();
        var now = now();
        int claimed = jdbc.update("INSERT INTO captcha_uses(token_hash,action,created_at) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                AuthHashes.token(token), action, now);
        if (claimed == 0) throw new ru.shturmanai.exception.BadRequestException("Проверка CAPTCHA уже использована");
        consume(now, List.of(daily("CAPTCHA_GLOBAL_DAY", now, positive("app.auth.captcha.day-limit", 0)),
                monthly("CAPTCHA_GLOBAL_MONTH", now, positive("app.auth.captcha.month-limit", 0))));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markCaptchaVerified(String token, String action) {
        lock.acquire();
        int updated = jdbc.update("""
                UPDATE captcha_uses SET status='VERIFIED',verified_at=clock_timestamp()
                WHERE token_hash=? AND action=? AND status='SENT'
                    AND created_at>=clock_timestamp()-interval '5 minutes'
                """, AuthHashes.token(token), action);
        if (updated != 1) throw new ru.shturmanai.exception.BadRequestException("Проверка CAPTCHA устарела");
    }

    /** Проверяется также в сервисе создания пользователя и в транзакции снятия запрета. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consumeCaptcha(String token, String action) {
        lock.acquire();
        if (token == null || token.isBlank() || token.length() > 4096)
            throw new ru.shturmanai.exception.BadRequestException("Пройди CAPTCHA");
        int updated = jdbc.update("""
                UPDATE captcha_uses SET status='CONSUMED' WHERE token_hash=? AND action=? AND status='VERIFIED'
                  AND verified_at>=clock_timestamp()-interval '5 minutes'
                """, AuthHashes.token(token), action);
        if (updated != 1) throw new ru.shturmanai.exception.BadRequestException("Проверка CAPTCHA не пройдена или уже использована");
    }

    public boolean registrationEnabled() {
        return Boolean.TRUE.equals(jdbc.query("SELECT enabled FROM service_switches WHERE service='REGISTRATION'",
                rs -> rs.next() && rs.getBoolean(1)));
    }

    public void requireRegistrationEnabled() {
        if (!registrationEnabled()) throw new ExternalServiceException("Регистрация временно закрыта");
    }

    private int positive(String key, int fallback) {
        String raw = settings.getString(key, Integer.toString(fallback));
        try {
            int value = Integer.parseInt(raw.trim());
            if (value <= 0 || value > 1_000_000) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException e) {
            throw new ExternalServiceException("Не настроены допустимые лимиты защиты регистрации");
        }
    }

    public boolean externalLimitsConfigured(String service) {
        try {
            positive("app.auth." + service + ".day-limit", 0);
            positive("app.auth." + service + ".month-limit", 0);
            return true;
        } catch (ExternalServiceException e) { return false; }
    }

    private OffsetDateTime now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs, row) ->
                rs.getObject(1, OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC));
    }

    private Rule sliding(String metric, String subject, OffsetDateTime now, long seconds, int limit) {
        return new Rule(metric, subject, now.minusSeconds(seconds), now.plusSeconds(seconds), limit);
    }
    private Rule daily(String metric, OffsetDateTime now, int limit) {
        var day = now.toLocalDate().atStartOfDay().atOffset(ZoneOffset.UTC);
        return new Rule(metric, "GLOBAL", day, day.plusDays(1), limit);
    }
    private Rule monthly(String metric, OffsetDateTime now, int limit) {
        var month = now.toLocalDate().withDayOfMonth(1).atStartOfDay().atOffset(ZoneOffset.UTC);
        return new Rule(metric, "GLOBAL", month, month.plusMonths(1), limit);
    }

    private void consume(OffsetDateTime now, List<Rule> rules) {
        long retry = 0L;
        for (Rule rule : rules) {
            // При изменении лимита вниз определяем, когда освободится именно нужное число мест.
            Long count = jdbc.queryForObject("SELECT count(*) FROM auth_attempts WHERE metric=? AND subject_hash=? AND created_at>=?",
                    Long.class, rule.metric(), rule.subject(), rule.start());
            if (count >= rule.limit()) {
                var reset = rule.reset();
                if (!"GLOBAL".equals(rule.subject())) {
                    OffsetDateTime oldest = jdbc.queryForObject("""
                            SELECT created_at FROM auth_attempts WHERE metric=? AND subject_hash=? AND created_at>=?
                            ORDER BY created_at,id OFFSET ? LIMIT 1
                            """, (rs, row) -> rs.getObject(1, OffsetDateTime.class),
                            rule.metric(), rule.subject(), rule.start(), count - rule.limit());
                    reset = oldest.plus(Duration.between(rule.start(), now));
                }
                retry = Math.max(retry, Math.max(1, Duration.between(now, reset).toSeconds() + 1));
            }
        }
        if (retry > 0) throw new TooManyRequestsException("Слишком много попыток. Повтори позже", retry);
        for (Rule rule : rules) jdbc.update("INSERT INTO auth_attempts(metric,subject_hash,created_at) VALUES (?,?,?)",
                rule.metric(), rule.subject(), now);
    }

    /** Минимальные рабочие сроки; окончательная политика хранения утверждается по G-09. */
    @Scheduled(fixedDelay = 3600000, initialDelay = 3600000)
    @Transactional
    public void cleanup() {
        lock.acquire();
        jdbc.update("DELETE FROM auth_attempts WHERE subject_hash<>'GLOBAL' AND created_at < clock_timestamp()-interval '24 hours'");
        jdbc.update("DELETE FROM auth_attempts WHERE subject_hash='GLOBAL' AND created_at < clock_timestamp()-interval '35 days'");
        jdbc.update("DELETE FROM captcha_uses WHERE created_at < clock_timestamp()-interval '24 hours'");
        jdbc.update("DELETE FROM email_verifications WHERE expires_at < clock_timestamp()");
        jdbc.update("DELETE FROM password_resets WHERE expires_at < clock_timestamp()");
    }
}
