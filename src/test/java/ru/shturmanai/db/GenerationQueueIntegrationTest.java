package ru.shturmanai.db;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.*;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import ru.shturmanai.ShturmanAiApplication;
import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.dto.response.GenerateJobResponse;
import ru.shturmanai.exception.GlobalExceptionHandler;
import ru.shturmanai.exception.IdempotencyException;
import ru.shturmanai.exception.QueueFullException;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.service.AiJobService;
import ru.shturmanai.service.AuthService;
import ru.shturmanai.service.ItineraryApplyService;
import ru.shturmanai.service.auth.PasswordResetService;
import ru.shturmanai.service.auth.PasswordResetStore;
import ru.shturmanai.service.auth.VerificationMailSender;
import ru.shturmanai.service.quota.QuotaService;
import ru.shturmanai.service.quota.QuotaType;
import ru.shturmanai.dto.request.LoginRequest;
import ru.shturmanai.exception.QuotaExceededException;
import ru.shturmanai.exception.UnauthorizedException;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.ai.AiRouteValidator;
import ru.shturmanai.security.JwtService;
import ru.shturmanai.security.JwtAuthenticationFilter;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.repository.RefreshTokenRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;
import ru.shturmanai.service.IdempotencyService;
import ru.shturmanai.service.ItineraryService;
import ru.shturmanai.service.provider.ProviderCallContext;
import ru.shturmanai.service.provider.ProviderCallGate;
import ru.shturmanai.service.provider.ProviderOperation;
import ru.shturmanai.service.provider.ProviderBudgetService;
import ru.shturmanai.exception.ProviderBudgetException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Реальный PostgreSQL и отдельные транзакции; ни одного оплачиваемого вызова. */
class GenerationQueueIntegrationTest {
    private static EmbeddedPostgres db;
    private static ConfigurableApplicationContext app;
    private static JdbcTemplate jdbc;
    private static ItineraryService itinerary;
    private static AiJobService jobs;
    private static IdempotencyService idempotency;
    private static TransactionTemplate tx;
    private static Path exports;

    @BeforeAll
    static void start() throws Exception {
        db = EmbeddedPostgres.builder().start();
        exports = Files.createTempDirectory("queue-test-exports");
        app = SpringApplication.run(ShturmanAiApplication.class,
                "--spring.profiles.active=test", "--server.address=127.0.0.1", "--server.port=0",
                "--spring.datasource.url=jdbc:postgresql://127.0.0.1:" + db.getPort() + "/postgres",
                "--spring.datasource.username=postgres", "--spring.datasource.password=",
                "--spring.flyway.enabled=true",
                "--spring.flyway.url=jdbc:postgresql://127.0.0.1:" + db.getPort() + "/postgres",
                "--spring.flyway.user=postgres", "--spring.flyway.password=",
                "--spring.jpa.hibernate.ddl-auto=validate", "--app.public-base-url=http://127.0.0.1",
                "--app.jwt.secret=" + UUID.randomUUID() + UUID.randomUUID(),
                "--app.jwt.access-token-ttl-minutes=30", "--app.jwt.refresh-token-ttl-days=7",
                "--app.geocoder.dgis-api-key=disabled", "--app.map.key=",
                "--app.geocoder.connect-timeout-seconds=3", "--app.geocoder.read-timeout-seconds=5",
                "--app.weather.connect-timeout-seconds=3", "--app.weather.read-timeout-seconds=5",
                "--app.ai.base-url=http://127.0.0.1:1/v1", "--app.ai.api-key=disabled",
                "--app.ai.model=disabled", "--app.ai.temperature=0.2", "--app.ai.max-tokens=2048",
                "--app.provider-budget.enabled=false", "--app.ai.connect-timeout-seconds=3", "--app.ai.read-timeout-seconds=5",
                "--app.ai.job-timeout-seconds=600", "--app.ai.chat-timeout-seconds=30",
                "--app.generation.polling-enabled=false", "--app.generation.max-concurrent=2",
                "--app.generation.max-waiting=2", "--app.generation.queue-timeout-seconds=300",
                "--app.account-erasure.enabled=true", "--app.account-erasure.cleanup-initial-delay-ms=3600000", "--app.export.dir=" + exports.toAbsolutePath());
        jdbc = app.getBean(JdbcTemplate.class);
        itinerary = app.getBean(ItineraryService.class);
        jobs = app.getBean(AiJobService.class);
        idempotency = app.getBean(IdempotencyService.class);
        tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
    }

    @AfterAll
    static void stop() throws Exception {
        if (app != null) app.close();
        if (db != null) db.close();
        if (exports != null) Files.deleteIfExists(exports);
    }

    @BeforeEach
    void clear() {
        jdbc.execute("TRUNCATE account_deletion_journal, account_erasure_files, users, trips, ai_generation_jobs, usage_counters, idempotency_records, provider_usage, provider_budget_thresholds, auth_attempts, captcha_uses, email_verifications, account_restrictions, password_resets RESTART IDENTITY CASCADE");
        // TRUNCATE users CASCADE also truncates planner_profiles (author FK); restore the migration seed.
        jdbc.update("""
                INSERT INTO planner_profiles(version,interests,rating,reviews,proximity,budget,group_weight,
                    diversity,season,smoothing_k,review_normalization,slow_points,slow_buffer,slow_transfer,
                    moderate_points,moderate_buffer,moderate_transfer,intense_points,intense_buffer,intense_transfer,reason)
                VALUES(1,30,15,10,15,10,10,5,5,5,'LOG_MAX',5,20,30,7,10,45,10,5,60,'Test seed')
                """);
        jdbc.update("DELETE FROM app_settings WHERE key LIKE 'app.provider-budget.%' OR key LIKE 'app.weather.monitor-%'");
        jdbc.update("UPDATE service_switches SET enabled=(service<>'REGISTRATION')");
        jdbc.update("DELETE FROM app_settings WHERE key LIKE 'app.auth.%' OR key LIKE 'app.rate-limit.%' OR key LIKE 'app.quotas.full-generation%' OR key LIKE 'app.quotas.partial-rebuild%' OR key='app.quotas.reserve-rebuild-per-day' OR key LIKE 'app.catalog.%' OR key LIKE 'app.quotas.publication%'");
    }

    private void budgetSetting(String name, String value) {
        jdbc.update("""
                INSERT INTO app_settings(key,value,value_type,version,updated_at)
                VALUES (?,?,'STRING',1,NOW()) ON CONFLICT(key) DO UPDATE SET value=excluded.value
                """, "app.provider-budget." + name, value);
    }

    private void configureBudget(long projectMoney, long dgisMoney) {
        budgetSetting("enabled", "true");
        for (String period : List.of("day", "month")) {
            for (String scope : List.of("project", "dgis", "weather", "ai")) {
                long money = switch (scope) {
                    case "project" -> projectMoney;
                    case "dgis" -> dgisMoney;
                    case "weather" -> 0;
                    default -> 1000;
                };
                budgetSetting(scope + "." + period + ".money-kopecks", Long.toString(money));
                budgetSetting(scope + "." + period + ".requests", "100");
            }
        }
        for (String scope : List.of("user.day", "generation.job")) {
            budgetSetting(scope + ".money-kopecks", "1000");
            budgetSetting(scope + ".requests", "100");
        }
        for (String op : List.of("dgis-places", "dgis-geocoder", "ai", "weather")) {
            for (String period : List.of("day", "month")) {
                budgetSetting("operation." + op + "." + period + ".money-kopecks", op.equals("weather") ? "0" : "1000");
                budgetSetting("operation." + op + "." + period + ".requests", "100");
            }
            budgetSetting("operation." + op + ".approved", "true");
            budgetSetting("operation." + op + ".reference", "TEST ONLY: no billable calls");
            budgetSetting("operation." + op + ".upper-bound-kopecks", op.equals("weather") ? "0" : "60");
        }
        budgetSetting("operation.ai.max-input-bytes", "10000");
        budgetSetting("operation.ai.max-output-tokens", "2000");
        budgetSetting("operation.ai.approved-model", "test-model");
        budgetSetting("operation.ai.approved-endpoint", "test-endpoint");
    }

    private ProviderCallGate gate() { return app.getBean(ProviderCallGate.class); }
    private ProviderBudgetService budget() { return app.getBean(ProviderBudgetService.class); }
    private int callCount() { return jdbc.queryForObject("SELECT COUNT(*)::int FROM provider_usage", Integer.class); }

    @Test
    void disabledAndUnconfirmedProviderNeverInvokesSupplier() {
        var ctx = new ProviderCallContext(user(), null);
        var calls = new AtomicInteger();
        assertThrows(ProviderBudgetException.class, () -> ctx.call(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, calls::incrementAndGet)));
        configureBudget(1000, 1000);
        budgetSetting("operation.dgis-places.approved", "false");
        assertThrows(ProviderBudgetException.class, () -> ctx.call(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, calls::incrementAndGet)));
        assertEquals(0, calls.get());
        assertEquals(0, callCount());
    }

    @Test
    void concurrentPlacesAndGeocoderShareOneBudget() throws Exception {
        configureBudget(1000, 100);
        var ctx = new ProviderCallContext(user(), null);
        var calls = new AtomicInteger();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> tryProvider(ctx, ProviderOperation.DGIS_PLACES, barrier, calls));
            var b = pool.submit(() -> tryProvider(ctx, ProviderOperation.DGIS_GEOCODER, barrier, calls));
            assertNotEquals(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
        assertEquals(1, calls.get());
        assertEquals(1, callCount());
        assertEquals(60L, jdbc.queryForObject("SELECT SUM(accounted_kopecks)::bigint FROM provider_usage", Long.class));
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*)::int FROM provider_budget_thresholds
                WHERE scope='PROVIDER:DGIS' AND metric='MONEY' AND threshold=50
                """, Integer.class));
    }

    private boolean tryProvider(ProviderCallContext ctx, ProviderOperation op, CyclicBarrier barrier, AtomicInteger calls)
            throws Exception {
        barrier.await(10, TimeUnit.SECONDS);
        try {
            ctx.call(() -> gate().execute(op, calls::incrementAndGet));
            return true;
        } catch (ProviderBudgetException e) {
            assertEquals("PROVIDER_BUDGET_LIMIT", e.getCode());
            assertNotNull(e.getRetryAfterSeconds());
            return false;
        }
    }

    @Test
    void globalBudgetBlocksDifferentProviderAndAiPayloadIsBounded() {
        configureBudget(100, 1000);
        var ctx = new ProviderCallContext(user(), null);
        ctx.run(() -> gate().execute(ProviderOperation.DGIS_PLACES, () -> "ok"));
        assertThrows(ProviderBudgetException.class, () -> ctx.call(() ->
                gate().execute(ProviderOperation.AI_COMPLETION, 10001, 1000, "test-model", "test-endpoint", () -> fail("payload"))));
        ProviderBudgetException limit = assertThrows(ProviderBudgetException.class, () -> ctx.call(() ->
                gate().execute(ProviderOperation.AI_COMPLETION, 100, 1000, "test-model", "test-endpoint", () -> fail("budget"))));
        assertEquals("PROVIDER_BUDGET_LIMIT", limit.getCode());
        assertEquals(1, callCount());
    }

    @Test
    void independentReservationSurvivesRollbackAndTimeoutAcrossPeriods() {
        configureBudget(1000, 100);
        long owner = user();
        var ctx = new ProviderCallContext(owner, null);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status ->
                ctx.run(() -> gate().execute(ProviderOperation.DGIS_PLACES, () -> {
                    assertEquals(1, callCount());
                    throw new IllegalStateException("simulated network timeout");
                }))));
        UUID id = jdbc.queryForObject("SELECT id FROM provider_usage", UUID.class);
        assertEquals("PENDING_RECONCILIATION", jdbc.queryForObject("SELECT status FROM provider_usage", String.class));
        jdbc.update("UPDATE provider_usage SET created_at=clock_timestamp()-interval '2 months'");
        assertThrows(ProviderBudgetException.class, () -> ctx.call(() ->
                gate().execute(ProviderOperation.DGIS_GEOCODER, () -> fail("old uncertain reservation must remain"))));
        budget().reconcile(id, 0L, "TEST: confirmed no cost", owner);
        budget().reconcile(id, 0L, "TEST: same confirmed amount", owner);
        assertThrows(ru.shturmanai.exception.ConflictException.class,
                () -> budget().reconcile(id, 10L, "TEST: conflict", owner));
        ctx.run(() -> gate().execute(ProviderOperation.DGIS_GEOCODER, () -> "ok"));
        assertEquals(2, callCount());
        assertEquals(60L, jdbc.queryForObject("SELECT SUM(accounted_kopecks)::bigint FROM provider_usage", Long.class));
    }

    @Test
    void perUserAndPerJobCapsAreIndependentAndSwitchIsReadImmediately() {
        configureBudget(1000, 1000);
        budgetSetting("user.day.requests", "2");
        budgetSetting("generation.job.requests", "1");
        long owner = user();
        var ctx = new ProviderCallContext(owner, 42L);
        ctx.run(() -> gate().execute(ProviderOperation.WEATHER_FORECAST, () -> "ok"));
        assertThrows(ProviderBudgetException.class, () -> ctx.call(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, () -> fail("job cap"))));
        var direct = new ProviderCallContext(owner, null);
        direct.run(() -> gate().execute(ProviderOperation.WEATHER_FORECAST, () -> "ok"));
        assertThrows(ProviderBudgetException.class, () -> direct.call(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, () -> fail("user cap"))));
        var another = new ProviderCallContext(user(), null);
        jdbc.update("UPDATE service_switches SET enabled=false WHERE service='PLACES'");
        assertThrows(ProviderBudgetException.class, () -> another.call(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, () -> fail("switch"))));
        assertEquals(2, callCount());
    }

    private void authSetting(String key, String value) {
        jdbc.update("""
                INSERT INTO app_settings(key,value,value_type,version,updated_at)
                VALUES (?,?,'STRING',1,NOW()) ON CONFLICT(key) DO UPDATE SET value=excluded.value
                """, key, value);
    }

    private ru.shturmanai.service.RateLimitService authLimits() {
        return app.getBean(ru.shturmanai.service.RateLimitService.class);
    }

    private ru.shturmanai.service.auth.AccountRiskService risks() {
        return app.getBean(ru.shturmanai.service.auth.AccountRiskService.class);
    }

    private void unverify(long id) { jdbc.update("UPDATE users SET email_verified_at=NULL WHERE id=?", id); }
    private void makeNew(long id) {
        jdbc.update("UPDATE users SET email_verified_at=clock_timestamp() AT TIME ZONE 'UTC' WHERE id=?", id);
    }

    private ru.shturmanai.service.auth.CaptchaService fakeCaptcha(AtomicInteger calls) {
        authSetting("app.auth.captcha.day-limit", "100");
        authSetting("app.auth.captcha.month-limit", "100");
        return new ru.shturmanai.service.auth.CaptchaService(new ru.shturmanai.service.auth.CaptchaVerifier() {
            @Override public boolean ready(ru.shturmanai.service.auth.CaptchaAction a) { return true; }
            @Override public String siteKey(ru.shturmanai.service.auth.CaptchaAction a) { return "test-site"; }
            @Override public void verify(ru.shturmanai.service.auth.CaptchaAction a, String token, String ip) {
                calls.incrementAndGet();
                if (token.startsWith("bad")) throw new ru.shturmanai.exception.BadRequestException("TEST: invalid CAPTCHA");
            }
        }, authLimits());
    }

    @Test
    void registrationWindowIsSharedAndIndependentOfRequestRollback() throws Exception {
        try (var pool = Executors.newFixedThreadPool(6)) {
            var barrier = new CyclicBarrier(6);
            var results = new ArrayList<Future<Boolean>>();
            for (int i=0;i<6;i++) results.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { authLimits().checkRegister("192.0.2.1"); return true; }
                catch (ru.shturmanai.exception.TooManyRequestsException e) { return false; }
            }));
            int accepted = 0;
            for (var result : results) if (result.get(20, TimeUnit.SECONDS)) accepted++;
            assertEquals(3, accepted);
        }
        jdbc.update("UPDATE auth_attempts SET created_at=clock_timestamp()-interval '2 minutes'");
        authLimits().checkRegister("192.0.2.1");
        authLimits().checkRegister("192.0.2.1");
        assertThrows(ru.shturmanai.exception.TooManyRequestsException.class,
                () -> authLimits().checkRegister("192.0.2.1"));
        authLimits().checkRegister("192.0.2.2");
        assertEquals(6, jdbc.queryForObject("SELECT COUNT(*)::int FROM auth_attempts WHERE metric='REGISTER_IP_HOUR'", Integer.class));
    }

    @Test
    void loginIdentifierLimitIsSharedAcrossAddressesAndNormalized() {
        for (int i=1;i<=5;i++) authLimits().checkLogin("192.0.2."+i, "User@example.com");
        assertThrows(ru.shturmanai.exception.TooManyRequestsException.class, () ->
                authLimits().checkLogin("192.0.2.99", "user@example.com"));
        authLimits().checkLogin("192.0.2.99", "other@example.com");
    }

    @Test
    void captchaProofMustBeVerifiedForCorrectActionAndCannotBeReused() {
        var calls = new AtomicInteger();
        var captcha = fakeCaptcha(calls);
        var register = ru.shturmanai.service.auth.CaptchaAction.REGISTER;
        var auth = app.getBean(ru.shturmanai.service.AuthService.class);
        var request = new ru.shturmanai.dto.request.RegisterRequest("register@test.example", "Pass1234", "Test", "test-token");
        assertThrows(ru.shturmanai.exception.ExternalServiceException.class, () -> captcha.verify(register, "test-token", "192.0.2.1"));
        assertEquals(0, calls.get());
        jdbc.update("UPDATE service_switches SET enabled=true WHERE service='REGISTRATION'");
        assertThrows(ru.shturmanai.exception.BadRequestException.class, () -> auth.register(request));
        assertThrows(ru.shturmanai.exception.BadRequestException.class,
                () -> captcha.verify(register, "bad-token", "192.0.2.1"));
        assertThrows(ru.shturmanai.exception.BadRequestException.class,
                () -> captcha.verify(register, "bad-token", "192.0.2.1"));
        captcha.verify(ru.shturmanai.service.auth.CaptchaAction.RISK_CHECK, "test-token", "192.0.2.1");
        assertThrows(ru.shturmanai.exception.BadRequestException.class, () -> auth.register(request));
        captcha.verify(register, "verified-token", "192.0.2.1");
        auth.register(new ru.shturmanai.dto.request.RegisterRequest("register@test.example", "Pass1234", "Test", "verified-token"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM users WHERE email_verified_at IS NULL", Integer.class));
        assertThrows(ru.shturmanai.exception.BadRequestException.class,
                () -> captcha.verify(register, "verified-token", "192.0.2.1"));
        assertThrows(ru.shturmanai.exception.BadRequestException.class,
                () -> auth.register(new ru.shturmanai.dto.request.RegisterRequest("other@test.example", "Pass1234", "Test", "verified-token")));
        assertEquals(3, calls.get());
    }

    @Test
    void emailProofIsBoundToUserExpiresAndMailQuotaCommitsBeforeSend() {
        authSetting("app.auth.mail.day-limit", "2");
        authSetting("app.auth.mail.month-limit", "2");
        var token = new java.util.concurrent.atomic.AtomicReference<String>();
        var deliveries = new AtomicInteger();
        var service = new ru.shturmanai.service.auth.EmailVerificationService(
                app.getBean(ru.shturmanai.service.auth.EmailVerificationStore.class),
                new ru.shturmanai.service.auth.VerificationMailSender() {
                    @Override public boolean ready() { return true; }
                    @Override public void sendPasswordReset(String email, String link) { fail("unexpected"); }
                    @Override public void send(String email, String raw) {
                        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM email_verifications WHERE token_hash=?",
                                Integer.class, ru.shturmanai.service.auth.AuthHashes.token(raw)));
                        token.set(raw);
                        deliveries.incrementAndGet();
                    }
                }, authLimits());
        long first = user(), second = user(), third = user();
        unverify(first); unverify(second); unverify(third);
        service.send(first, "192.0.2.1");
        String original = token.get();
        assertNotEquals(original, jdbc.queryForObject("SELECT token_hash FROM email_verifications WHERE user_id=?", String.class, first));
        assertThrows(ru.shturmanai.exception.TooManyRequestsException.class, () -> service.send(first, "192.0.2.1"));
        assertThrows(ru.shturmanai.exception.BadRequestException.class, () -> service.verify(second, "192.0.2.2", original));
        service.verify(first, "192.0.2.1", original);
        assertEquals(ru.shturmanai.service.auth.AccountRiskService.Category.NEW, risks().requireEligible(first));
        assertThrows(ru.shturmanai.exception.BadRequestException.class, () -> service.verify(first, "192.0.2.1", original));
        service.send(second, "192.0.2.2");
        jdbc.update("UPDATE email_verifications SET expires_at=clock_timestamp()-interval '1 second' WHERE user_id=?", second);
        assertThrows(ru.shturmanai.exception.BadRequestException.class, () -> service.verify(second, "192.0.2.2", token.get()));
        assertThrows(ru.shturmanai.exception.TooManyRequestsException.class, () -> service.send(third, "192.0.2.3"));
        assertEquals(2, deliveries.get());
    }

    @Test
    void unverifiedAccountCannotEnqueueOrSpendAndNewAccountsShareTwentyPercent() {
        configureBudget(1000, 1000);
        long owner = user(), other = user(), third = user(), regular = user();
        unverify(owner);
        long tripId = trip(owner);
        var denied = new ProviderCallContext(owner, null);
        assertThrows(ru.shturmanai.exception.AccountAccessException.class,
                () -> denied.call(() -> gate().execute(ProviderOperation.DGIS_PLACES, () -> fail("unverified account"))));
        assertThrows(ru.shturmanai.exception.AccountAccessException.class,
                () -> enqueue(owner, tripId, key()));
        assertEquals(0, quota(owner));
        makeNew(owner); makeNew(other); makeNew(third);
        for (long id : List.of(owner, other, third)) new ProviderCallContext(id, null).run(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, () -> "ok"));
        assertThrows(ProviderBudgetException.class, () -> denied.call(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, () -> fail("new cohort cap"))));
        new ProviderCallContext(regular, null).run(() -> gate().execute(ProviderOperation.DGIS_PLACES, () -> "ok"));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*)::int FROM provider_usage WHERE account_category='NEW'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM provider_usage WHERE account_category='REGULAR'", Integer.class));
    }

    @Test
    void repeatedNewAccountCallsRequireRiskProofAndOpsBlockCannotBeClearedByCaptcha() {
        configureBudget(1000, 1000);
        authSetting("app.auth.new-account-requests-before-check", "1");
        long owner = user(), operator = user();
        makeNew(owner);
        var ctx = new ProviderCallContext(owner, null);
        ctx.run(() -> gate().execute(ProviderOperation.DGIS_PLACES, () -> "ok"));
        var denied = assertThrows(ru.shturmanai.exception.AccountAccessException.class,
                () -> ctx.call(() -> gate().execute(ProviderOperation.DGIS_PLACES, () -> fail("risk check"))));
        assertEquals("CAPTCHA_REQUIRED", denied.getCode());
        var challenge = risks().challengeId(owner);
        var captcha = fakeCaptcha(new AtomicInteger());
        captcha.verify(ru.shturmanai.service.auth.CaptchaAction.RISK_CHECK, "risk-token", "192.0.2.2");
        risks().clearAfterCaptcha(owner, challenge, "risk-token");
        ctx.run(() -> gate().execute(ProviderOperation.DGIS_PLACES, () -> "ok"));
        risks().setRestriction(owner, operator, "CHALLENGE_REQUIRED", 3600L, "TEST");
        var replaced = risks().challengeId(owner);
        captcha.verify(ru.shturmanai.service.auth.CaptchaAction.RISK_CHECK, "risk-token2", "192.0.2.2");
        risks().setRestriction(owner, operator, "BLOCKED", null, "TEST");
        assertThrows(ru.shturmanai.exception.ConflictException.class,
                () -> risks().clearAfterCaptcha(owner, replaced, "risk-token2"));
        assertEquals("ACCOUNT_RESTRICTED", assertThrows(ru.shturmanai.exception.AccountAccessException.class,
                () -> risks().requireEligible(owner)).getCode());
        risks().setRestriction(owner, operator, "CLEAR", null, "TEST");
        assertEquals(ru.shturmanai.service.auth.AccountRiskService.Category.NEW, risks().requireEligible(owner));
    }

    private long user() {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, full_name, created_at, updated_at,email_verified_at)
                VALUES (?, 'hash', 'Test', NOW(), NOW(), (clock_timestamp() AT TIME ZONE 'UTC')-interval '2 days') RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.example");
    }

    private long trip(long user) {
        return jdbc.queryForObject("""
                INSERT INTO trips (owner_id, title, city, city_latitude, city_longitude, city_timezone,
                start_date, end_date, budget, status, created_at, updated_at)
                VALUES (?, 'Test', 'Казань', 55.79, 49.10, 'Europe/Moscow', '2027-05-10', '2027-05-11',
                10000, 'DRAFT', NOW(), NOW()) RETURNING id
                """, Long.class, user);
    }

    @Test
    void privateLogisticsPersistAndAreOwnerOnlyAndStampedIntoJob() {
        long owner=user(), member=user(), stranger=user(), trip=trip(owner);
        joinTrip(owner,trip,member);
        var service=app.getBean(ru.shturmanai.service.TripLogisticsService.class);
        var first=LocalDate.of(2027,5,10);
        var pos=new ru.shturmanai.ai.TripLogistics.Position(new java.math.BigDecimal("55.79"),
                new java.math.BigDecimal("49.10"),"PRIVATE-LODGING");
        var logistics=new ru.shturmanai.ai.TripLogistics(
                new ru.shturmanai.ai.TripLogistics.Endpoint(pos,30),null,
                List.of(new ru.shturmanai.ai.TripLogistics.Stay(first,first.plusDays(1),pos,true,true)));
        long prior=routeVersion(trip);
        var saved=service.save(owner,trip,new ru.shturmanai.service.TripLogisticsService.Update(
                prior,LocalTime.of(10,0),null,logistics));
        assertEquals(routeVersion(trip),saved.routeVersion());
        assertTrue(saved.routeVersion()>prior);
        assertEquals(LocalTime.of(10,30),saved.days().getFirst().windowStart());
        assertEquals(logistics,service.get(owner,trip).logistics());
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.get(member,trip));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.get(stranger,trip));
        assertThrows(RouteChangedException.class,()->service.save(owner,trip,
                new ru.shturmanai.service.TripLogisticsService.Update(prior,null,null,null)));
        var job=itinerary.startGeneration(owner,trip,new GenerateItineraryRequest(false,null,null),key());
        String payload=jobs.getOwned(owner,job.jobId()).getRequestPayload();
        assertFalse(payload.contains("PRIVATE-LODGING"));
        var request=app.getBean(tools.jackson.databind.json.JsonMapper.class)
                .readValue(payload,ru.shturmanai.ai.RouteGenerationRequest.class);
        assertEquals(30,request.constraints().logistics().arrival().reserveMinutes());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.save(owner,trip,
                new ru.shturmanai.service.TripLogisticsService.Update(routeVersion(trip),null,null,null)));
    }

    @Test
    void invalidReserveWindowRejectedBeforeConsumingQuota() {
        long owner=user(), trip=trip(owner);
        jdbc.update("UPDATE trips SET end_date=start_date WHERE id=?",trip);
        var service=app.getBean(ru.shturmanai.service.TripLogisticsService.class);
        var pos=new ru.shturmanai.ai.TripLogistics.Position(new java.math.BigDecimal("55.79"),
                new java.math.BigDecimal("49.10"),null);
        var logistics=new ru.shturmanai.ai.TripLogistics(
                new ru.shturmanai.ai.TripLogistics.Endpoint(pos,30),
                new ru.shturmanai.ai.TripLogistics.Endpoint(pos,60),List.of());
        service.save(owner,trip,new ru.shturmanai.service.TripLogisticsService.Update(routeVersion(trip),
                LocalTime.of(10,0),LocalTime.of(19,0),logistics));
        var request=new GenerateItineraryRequest(false,null,null,
                new GenerateItineraryRequest.PlanningRequest(LocalTime.of(12,0),LocalTime.of(13,0),List.of(),false));
        assertThrows(BadRequestException.class,()->itinerary.startGeneration(owner,trip,request,key()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM ai_generation_jobs WHERE trip_id=?",Integer.class,trip));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM usage_counters WHERE subject_id=?",Integer.class,owner));
    }

    @Test
    void dailyPlanningPersistsAgendaAndMealBudgetAndKeepsAgesPrivate() {
        long owner=user(), member=user(), trip=trip(owner);
        joinTrip(owner,trip,member);
        jdbc.update("UPDATE trips SET children_count=1,people_count=2 WHERE id=?",trip);
        var daily=app.getBean(ru.shturmanai.service.DailyPlanningService.class);
        var meal=new ru.shturmanai.ai.DailyPlanningSettings.Meal(ru.shturmanai.ai.DailyPlanningSettings.MealKind.LUNCH,
                ru.shturmanai.ai.DailyPlanningSettings.MealMode.BREAK,LocalTime.of(12,0),LocalTime.of(15,0),60,
                new java.math.BigDecimal("500"),"PRIVATE-PREFERENCE");
        var settings=new ru.shturmanai.ai.DailyPlanningSettings(List.of(new ru.shturmanai.ai.DailyPlanningSettings.Child(5)),List.of(meal));
        var state=daily.save(owner,trip,new ru.shturmanai.service.DailyPlanningService.Update(routeVersion(trip),settings));
        assertEquals(settings,state.settings());
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->daily.get(member,trip));
        assertThrows(RouteChangedException.class,()->daily.save(owner,trip,new ru.shturmanai.service.DailyPlanningService.Update(state.routeVersion()-1,null)));
        var job=enqueue(owner,trip,key());
        applyCatalogJob(owner,job,List.of(planningPlace("daily-a"),planningPlace("daily-b")));
        assertEquals(2,daily.get(owner,trip).days().size());
        var shared=daily.agenda(member,trip);
        assertEquals(2,shared.size());
        String view=app.getBean(tools.jackson.databind.json.JsonMapper.class).writeValueAsString(shared);
        assertFalse(view.contains("PRIVATE-PREFERENCE")); assertFalse(view.contains("\"age\""));
        var budget=tripBudget().get(owner,trip);
        assertEquals(0,new java.math.BigDecimal("2000").compareTo(budget.plannedByCategory().get("FOOD")));
        assertTrue(budget.breakdown().articles().stream().anyMatch(a->a.meal()==ru.shturmanai.ai.DailyPlanningSettings.MealKind.LUNCH));
    }

    @Test
    void ageTierPriceRoundTripsThroughPostgresAndUsesIndividualChildAges() {
        long owner=user(),trip=trip(owner);
        jdbc.update("UPDATE trips SET children_count=2,people_count=3 WHERE id=?",trip);
        var daily=app.getBean(ru.shturmanai.service.DailyPlanningService.class);
        var settings=new ru.shturmanai.ai.DailyPlanningSettings(List.of(new ru.shturmanai.ai.DailyPlanningSettings.Child(4),
                new ru.shturmanai.ai.DailyPlanningSettings.Child(10)),List.of());
        daily.save(owner,trip,new ru.shturmanai.service.DailyPlanningService.Update(routeVersion(trip),settings));
        var job=enqueue(owner,trip,key());
        applyCatalogJob(owner,job,List.of(planningPlace("age-museum")));
        var id=pointId(trip,"age-museum");
        var rates=List.of(new ru.shturmanai.entity.AgeRate(0,6,new java.math.BigDecimal("0")),
                new ru.shturmanai.entity.AgeRate(7,17,new java.math.BigDecimal("200")));
        var price=new ru.shturmanai.dto.request.UpdatePriceRequest(routeVersion(trip),
                ru.shturmanai.entity.PriceTerms.Quality.CONFIRMED,ru.shturmanai.entity.PriceTerms.Unit.PER_PERSON,
                new java.math.BigDecimal("500"),null,"Прайс",LocalDate.of(2026,1,1),rates);
        var b=tripBudget().setPrice(owner,trip,id,ru.shturmanai.entity.BudgetArticleKind.VISIT,price);
        assertEquals(0,new java.math.BigDecimal("700").compareTo(b.breakdown().confirmedPlanned()));
        var stored=app.getBean(ru.shturmanai.repository.RoutePointRepository.class).findById(id).orElseThrow();
        assertEquals(rates,stored.getVisitPrice().getAgeRates());
    }

    private ru.shturmanai.service.BudgetService tripBudget() {
        return app.getBean(ru.shturmanai.service.BudgetService.class);
    }
    private long budgetPoint(long trip) {
        long day=jdbc.queryForObject("INSERT INTO day_plans(trip_id,day_number,date,created_at,updated_at) VALUES (?,1,'2027-05-10',NOW(),NOW()) RETURNING id",Long.class,trip);
        return jdbc.queryForObject("""
                INSERT INTO route_points(day_plan_id,type,name,order_index,source,cost_source,currency,created_at,updated_at)
                VALUES(?,'ATTRACTION','Музей',1,'USER','ESTIMATE','RUB',NOW(),NOW()) RETURNING id
                """,Long.class,day);
    }
    private ru.shturmanai.dto.request.UpdatePriceRequest confirmedPrice(long trip,String amount) {
        return new ru.shturmanai.dto.request.UpdatePriceRequest(routeVersion(trip),
                ru.shturmanai.entity.PriceTerms.Quality.CONFIRMED,ru.shturmanai.entity.PriceTerms.Unit.PER_GROUP,
                new java.math.BigDecimal(amount),null,"Прайс музея",java.time.LocalDate.of(2026,1,1));
    }
    @Test
    void budgetPricesPaymentsLimitsAndProtectionUsePostgres() {
        long owner=user(), trip=trip(owner), point=budgetPoint(trip);
        var service=tripBudget();
        var price=service.setPrice(owner,trip,point,ru.shturmanai.entity.BudgetArticleKind.VISIT,confirmedPrice(trip,"1000"));
        assertEquals(0,new java.math.BigDecimal("1000").compareTo(price.forecast()));
        assertEquals("CONFIRMED",jdbc.queryForObject("SELECT visit_price_quality FROM route_points WHERE id=?",String.class,point));
        service.setLimit(owner,trip,ru.shturmanai.entity.BudgetCategory.TICKETS,routeVersion(trip),new java.math.BigDecimal("999"));
        var request=new ru.shturmanai.service.BudgetService.ExpenseRequest(ru.shturmanai.entity.BudgetCategory.TICKETS,
                new java.math.BigDecimal("300"),null,"Аванс",point,ru.shturmanai.entity.BudgetArticleKind.VISIT,false,null);
        var expense=service.addExpense(owner,trip,request,ru.shturmanai.entity.Expense.ExpenseSource.MANUAL);
        var b=service.get(owner,trip);
        assertEquals(0,new java.math.BigDecimal("1000").compareTo(b.forecast()));
        assertEquals(0,new java.math.BigDecimal("700").compareTo(b.breakdown().unpaidKnown()));
        assertTrue(b.breakdown().categories().get(ru.shturmanai.entity.BudgetCategory.TICKETS).exceedsLimit());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->app.getBean(ru.shturmanai.service.CatalogPointWriter.class)
                .updateFlags(owner,trip,point,new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip),null,null,false)));
        service.deleteExpense(owner,trip,expense.id());
        assertEquals(0,service.get(owner,trip).factTotal().signum());
    }
    @Test
    void expenseEditsAndDeletesRejectStaleTokenV52() {
        long owner=user(), trip=trip(owner);
        var service=tripBudget();
        var category=ru.shturmanai.entity.BudgetCategory.FOOD;
        var source=ru.shturmanai.entity.Expense.ExpenseSource.MANUAL;
        var expense=service.addExpense(owner,trip,new ru.shturmanai.service.BudgetService.ExpenseRequest(
                category,new java.math.BigDecimal("100"),null,"old"),source);
        var old=service.expenses(owner,trip).getFirst();
        assertNotNull(old.updatedAt());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.updateExpense(owner,trip,expense.id(),
                new ru.shturmanai.service.BudgetService.ExpenseRequest(category,null,null,"stale",null,null,null,null,
                        routeVersion(trip),old.updatedAt().minusSeconds(1))));
        service.updateExpense(owner,trip,expense.id(),
                new ru.shturmanai.service.BudgetService.ExpenseRequest(category,null,null,"new",null,null,null,null,
                        routeVersion(trip),old.updatedAt()));
        var current=service.expenses(owner,trip).getFirst();
        assertEquals("new",current.note());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.deleteExpense(owner,trip,expense.id(),
                routeVersion(trip),old.updatedAt()));
        service.deleteExpense(owner,trip,expense.id(),routeVersion(trip),current.updatedAt());
        assertTrue(service.expenses(owner,trip).isEmpty());
    }
    @Test
    void budgetConfirmationIsBoundToRevisionAndCannotConfirmRed() {
        long owner=user(),trip=trip(owner),point=budgetPoint(trip);
        var service=tripBudget();
        var orange=service.setPrice(owner,trip,point,ru.shturmanai.entity.BudgetArticleKind.VISIT,confirmedPrice(trip,"10500"));
        assertTrue(orange.requiresOwnerConfirmation());
        assertFalse(service.confirm(owner,trip,orange.revision()).requiresOwnerConfirmation());
        var changed=service.setPrice(owner,trip,point,ru.shturmanai.entity.BudgetArticleKind.VISIT,confirmedPrice(trip,"10600"));
        assertTrue(changed.requiresOwnerConfirmation());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.confirm(owner,trip,orange.revision()));
        var red=service.setPrice(owner,trip,point,ru.shturmanai.entity.BudgetArticleKind.VISIT,confirmedPrice(trip,"11000.01"));
        assertEquals("RED",red.state());
        assertThrows(BadRequestException.class,()->service.confirm(owner,trip,red.revision()));
    }
    @Test
    void budgetRejectsOtherOwnerStaleRouteAndUnsubstantiatedPrice() {
        long owner=user(),trip=trip(owner),point=budgetPoint(trip);
        long other=user();var service=tripBudget();
        var kind=ru.shturmanai.entity.BudgetArticleKind.VISIT;
        var valid=confirmedPrice(trip,"1000");
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.setPrice(other,trip,point,kind,valid));
        var unsupported=new ru.shturmanai.dto.request.UpdatePriceRequest(routeVersion(trip),
                ru.shturmanai.entity.PriceTerms.Quality.CONFIRMED,ru.shturmanai.entity.PriceTerms.Unit.PER_GROUP,
                new java.math.BigDecimal("1000"),null,null,null);
        assertThrows(BadRequestException.class,()->service.setPrice(owner,trip,point,kind,unsupported));
        service.setPrice(owner,trip,point,kind,valid);
        assertThrows(ru.shturmanai.exception.RouteChangedException.class,()->service.setPrice(owner,trip,point,kind,valid));
    }

    private ru.shturmanai.service.TravelerProfileService travelerProfiles() {
        return app.getBean(ru.shturmanai.service.TravelerProfileService.class);
    }
    private ru.shturmanai.ai.TravelerPreferences travelerPreferences() {
        return new ru.shturmanai.ai.TravelerPreferences(List.of(ru.shturmanai.ai.TravelerPreferences.Category.ACTIVE_RECREATION),
                List.of(ru.shturmanai.ai.TravelerPreferences.Category.SHOPPING),ru.shturmanai.ai.Pace.SLOW,
                ru.shturmanai.ai.TravelerPreferences.TransportPreference.WALK,4,45,LocalTime.of(9,0),LocalTime.of(19,0),
                List.of(ru.shturmanai.ai.TravelerPreferences.FoodPreference.LOCAL_CUISINE),null,false);
    }
    private ru.shturmanai.dto.request.UpdateTravelerProfileRequest profileRequest(UUID revision,boolean store,boolean allowAi) {
        return new ru.shturmanai.dto.request.UpdateTravelerProfileRequest(revision,store,allowAi,travelerPreferences());
    }

    @Test
    void travelerProfileRequiresConsentAndIsolatedVersionedCrud() {
        long owner=user(),other=user(),trip=trip(owner);
        var service=travelerProfiles();
        assertFalse(service.get(owner).saved());assertFalse(service.get(owner).allowAi());
        assertThrows(BadRequestException.class,()->service.save(owner,profileRequest(null,false,true)));
        assertFalse(service.get(owner).saved());
        var first=service.save(owner,profileRequest(null,true,false));
        assertTrue(first.saved());assertFalse(first.allowAi());assertNull(first.aiConsentedAt());
        assertEquals(travelerPreferences().validated(),service.get(owner).preferences());
        assertFalse(service.get(other).saved());
        assertTrue(service.forAi(owner,trip,true).isEmpty());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.save(owner,profileRequest(null,true,true)));
        var second=service.save(owner,profileRequest(first.revision(),true,true));
        assertTrue(second.allowAi());assertNotNull(second.aiConsentedAt());assertNotEquals(first.revision(),second.revision());
        assertTrue(service.forAi(owner,trip,true).isPresent());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.delete(owner,first.revision()));
        service.delete(owner,second.revision());service.delete(owner,second.revision());
        assertFalse(service.get(owner).saved());assertTrue(service.forAi(owner,trip,true).isEmpty());
        var recreated=service.save(owner,profileRequest(null,true,true));
        assertNotEquals(second.revision(),recreated.revision());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.delete(owner,second.revision()));
    }

    @Test
    void travelerMemoryIsNotSharedWithParticipantsInvitationsOrPublicLinks() {
        long owner=user(),member=user(),other=user(),trip=trip(owner),otherTrip=trip(other);
        var service=travelerProfiles();
        service.save(owner,profileRequest(null,true,true));service.save(member,profileRequest(null,true,true));
        assertTrue(service.forAi(owner,trip,false).isEmpty());assertTrue(service.forAi(owner,otherTrip,true).isEmpty());
        assertTrue(service.forAi(member,trip,true).isEmpty());assertTrue(service.forAi(owner,trip,true).isPresent());
        jdbc.update("""
                INSERT INTO invitations(trip_id,token_hash,created_by,created_at,expires_at)
                VALUES(?,?,?,NOW(),(clock_timestamp() AT TIME ZONE 'UTC')+interval '1 hour')
                """,trip,"secure-test-hash",owner);
        assertTrue(service.forAi(owner,trip,true).isEmpty());
        jdbc.update("UPDATE invitations SET revoked_at=NOW() WHERE trip_id=?",trip);
        assertTrue(service.forAi(owner,trip,true).isPresent());
        jdbc.update("INSERT INTO shared_links(trip_id,token,created_by,created_at) VALUES(?,?,?,NOW())",trip,"profile-test-token",owner);
        assertTrue(service.forAi(owner,trip,true).isEmpty());
        jdbc.update("UPDATE shared_links SET expires_at=(clock_timestamp() AT TIME ZONE 'UTC')-interval '1 hour' WHERE trip_id=?",trip);
        assertTrue(service.forAi(owner,trip,true).isPresent());
        jdbc.update("INSERT INTO trip_members(trip_id,user_id,role,created_at,created_by) VALUES(?,?,'PARTICIPANT',NOW(),?)",trip,member,owner);
        assertTrue(service.forAi(owner,trip,true).isEmpty());assertTrue(service.forAi(member,trip,true).isEmpty());
    }

    @Test
    void travelerProfileIsNotCopiedIntoQueuedJobAndConsentCanBeRevokedBeforeDispatch() {
        long owner=user(),trip=trip(owner);
        var profiles=travelerProfiles();
        var profile=profiles.save(owner,profileRequest(null,true,true));
        var job=itinerary.startGeneration(owner,trip,new GenerateItineraryRequest(false,null,null,null,true),key());
        String payload=jdbc.queryForObject("SELECT request_payload FROM ai_generation_jobs WHERE id=?",String.class,job.jobId());
        assertTrue(payload.contains("\"useTravelerProfile\":true"));
        assertFalse(payload.contains("ACTIVE_RECREATION"));assertFalse(payload.contains("favoriteCategories"));
        assertFalse(payload.contains("LOCAL_CUISINE"));
        profiles.save(owner,profileRequest(profile.revision(),true,false));
        assertTrue(profiles.forAi(owner,trip,true).isEmpty());assertNotNull(profiles.defaults(owner));
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM traveler_profiles WHERE user_id=?",Integer.class,owner));
    }

    @Test
    void deletingAccountCascadesPersonalProfileWithoutCreatingHistory() {
        long owner=user();var service=travelerProfiles();service.save(owner,profileRequest(null,true,true));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM chat_messages WHERE user_id=?",Integer.class,owner));
        jdbc.update("DELETE FROM users WHERE id=?",owner);
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM traveler_profiles WHERE user_id=?",Integer.class,owner));
    }

    private ru.shturmanai.service.GroupInterestService groupInterests() {
        return app.getBean(ru.shturmanai.service.GroupInterestService.class);
    }
    private ru.shturmanai.service.TripNotificationService tripNotifications() {
        return app.getBean(ru.shturmanai.service.TripNotificationService.class);
    }
    private ru.shturmanai.service.TripAccessService tripAccess() {
        return app.getBean(ru.shturmanai.service.TripAccessService.class);
    }
    private void joinTrip(long owner,long trip,long member) {
        var access=tripAccess();
        access.acceptInvitation(member,access.createInvitation(owner,trip).token());
    }
    private ru.shturmanai.dto.request.UpdateGroupInterestsRequest groupVote(UUID revision,
            List<ru.shturmanai.ai.TravelerPreferences.Category> liked,
            List<ru.shturmanai.ai.TravelerPreferences.Category> disliked) {
        return new ru.shturmanai.dto.request.UpdateGroupInterestsRequest(revision,
                new ru.shturmanai.ai.GroupTravelInterests.Selection(liked,disliked));
    }

    @Test
    void groupVotesAreExplicitPrivateToMembershipAndVersioned() {
        long owner=user(),member=user(),other=user(),stranger=user(),trip=trip(owner);
        joinTrip(owner,trip,member);
        joinTrip(owner,trip,other);
        travelerProfiles().save(member,profileRequest(null,true,true));
        var groups=groupInterests();
        var nature=ru.shturmanai.ai.TravelerPreferences.Category.NATURE;
        var museums=ru.shturmanai.ai.TravelerPreferences.Category.MUSEUMS;
        assertTrue(groups.forPlanning(owner,trip).isEmpty());
        assertFalse(groups.get(owner,trip).canEditOwn());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->groups.get(stranger,trip));
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->groups.save(owner,trip,groupVote(null,List.of(nature),List.of())));
        long version=routeVersion(trip);
        var first=groups.save(member,trip,groupVote(null,List.of(nature),List.of()));
        assertTrue(first.canEditOwn());assertNotNull(first.own().revision());
        assertTrue(routeVersion(trip)>version);
        long afterFirst=routeVersion(trip);
        var same=groups.save(member,trip,groupVote(first.own().revision(),List.of(nature),List.of()));
        assertEquals(first.own().revision(),same.own().revision());
        assertEquals(afterFirst,routeVersion(trip));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->groups.save(member,trip,groupVote(null,List.of(museums),List.of())));
        var second=groups.save(other,trip,groupVote(null,List.of(museums),List.of(nature)));
        assertNotEquals(first.own().revision(),second.own().revision());
        var summary=groups.get(owner,trip);
        assertNull(summary.own());
        assertEquals(2,summary.group().contributors());
        assertTrue(summary.group().categories().contains(new ru.shturmanai.ai.GroupTravelInterests.Tally(nature,1,1)));
        assertTrue(summary.group().categories().contains(new ru.shturmanai.ai.GroupTravelInterests.Tally(museums,1,0)));
        assertFalse(summary.group().categories().stream().anyMatch(t->t.category()==ru.shturmanai.ai.TravelerPreferences.Category.ACTIVE_RECREATION));
        assertEquals(first.own().revision(),groups.get(member,trip).own().revision());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->groups.delete(member,trip,second.own().revision()));
        groups.delete(member,trip,first.own().revision());
        groups.delete(member,trip,first.own().revision());
        assertNull(groups.get(member,trip).own());
        assertEquals(1,groups.get(owner,trip).group().contributors());
    }

    @Test
    void groupChangeInvalidatesJobsWithoutCopyingPreferencesIntoQueue() {
        long owner=user(),member=user(),trip=trip(owner);
        joinTrip(owner,trip,member);
        var groups=groupInterests();
        var first=groups.save(member,trip,groupVote(null,List.of(ru.shturmanai.ai.TravelerPreferences.Category.PARKS),List.of()));
        var job=itinerary.startGeneration(owner,trip,new GenerateItineraryRequest(false,null,null),key());
        String payload=jobs.getOwned(owner,job.jobId()).getRequestPayload();
        assertFalse(payload.contains("groupInterests"));assertFalse(payload.contains("PARKS"));
        var claim=jobs.claimNext().orElseThrow();
        assertEquals(job.jobId(),claim.id());
        jobs.requireCurrent(claim.id());
        groups.save(member,trip,groupVote(first.own().revision(),List.of(ru.shturmanai.ai.TravelerPreferences.Category.NATURE),List.of()));
        assertThrows(RouteChangedException.class,()->jobs.requireCurrent(claim.id()));
        jobs.fail(claim.id(),"ROUTE_CHANGED");
        assertEquals(AiJobStatus.FAILED,jobs.getOwned(owner,job.jobId()).getStatus());
    }

    @Test
    void routeNotificationCoalescesTransactionAndNewEventCannotBeReadWithOldId() {
        long owner=user(),member=user(),other=user(),stranger=user(),trip=trip(owner);
        joinTrip(owner,trip,member);joinTrip(owner,trip,other);
        var inbox=tripNotifications();
        assertTrue(inbox.inbox(member,false,50).isEmpty());
        long point=Objects.requireNonNull(tx.execute(status->{
            long id=budgetPoint(trip);
            var first=inbox.inbox(member,true,50).getFirst();
            jdbc.update("UPDATE route_points SET name='Музей центра' WHERE id=?",id);
            assertEquals(first.eventId(),inbox.inbox(member,true,50).getFirst().eventId());
            return id;
        }));
        var a=inbox.inbox(member,true,50).getFirst();
        var b=inbox.inbox(other,true,50).getFirst();
        assertEquals(trip,a.tripId().longValue());
        assertNotEquals(a.eventId(),b.eventId());
        assertEquals("ROUTE_CHANGED",a.kind());assertNull(a.readAt());
        assertEquals(1,inbox.inbox(member,false,50).size());
        assertTrue(inbox.inbox(owner,false,50).isEmpty());
        assertTrue(inbox.inbox(stranger,false,50).isEmpty());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->inbox.read(stranger,trip,a.eventId()));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->inbox.read(other,trip,a.eventId()));
        inbox.read(member,trip,a.eventId());
        var read=inbox.inbox(member,false,50).getFirst();
        assertNotNull(read.readAt());
        inbox.read(member,trip,a.eventId());
        assertEquals(read.readAt(),inbox.inbox(member,false,50).getFirst().readAt());
        assertTrue(inbox.inbox(member,true,50).isEmpty());
        jdbc.update("UPDATE trips SET version=version+1 WHERE id=?",trip);
        jdbc.update("UPDATE route_points SET updated_at=clock_timestamp() WHERE id=?",point);
        assertEquals(a.eventId(),inbox.inbox(member,false,50).getFirst().eventId());
        jdbc.update("UPDATE route_points SET name='Новый музей' WHERE id=?",point);
        var newer=inbox.inbox(member,true,50).getFirst();
        assertNotEquals(a.eventId(),newer.eventId());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->inbox.read(member,trip,a.eventId()));
        assertTrue(inbox.inbox(other,true,50).size()==1);
    }

    @Test
    void routeNotificationsRollBackWithChangesAndCascadeWhenTripDeleted() {
        long owner=user(),member=user(),trip=trip(owner);
        joinTrip(owner,trip,member);
        long point=budgetPoint(trip);
        var inbox=tripNotifications();
        var prior=inbox.inbox(member,true,50).getFirst();
        tx.executeWithoutResult(status->{
            jdbc.update("UPDATE route_points SET name='Отмена' WHERE id=?",point);
            status.setRollbackOnly();
        });
        assertEquals(prior.eventId(),inbox.inbox(member,true,50).getFirst().eventId());
        jdbc.update("DELETE FROM day_plans WHERE trip_id=?",trip);
        assertNotEquals(prior.eventId(),inbox.inbox(member,true,50).getFirst().eventId());
        jdbc.update("DELETE FROM trips WHERE id=?",trip);
        assertTrue(inbox.inbox(member,false,50).isEmpty());
    }

    @Test
    void removedMembershipCannotReadChatVotesOrNotificationsAndRejoinStartsClean() {
        long owner=user(),member=user(),trip=trip(owner);
        joinTrip(owner,trip,member);
        var groups=groupInterests();var inbox=tripNotifications();
        var chat=app.getBean(ru.shturmanai.service.ChatStore.class);
        var chatService=app.getBean(ru.shturmanai.service.ChatService.class);
        groups.save(member,trip,groupVote(null,List.of(ru.shturmanai.ai.TravelerPreferences.Category.MUSEUMS),List.of()));
        budgetPoint(trip);
        var event=inbox.inbox(member,true,50).getFirst();
        chat.saveUserMessage(member,trip,null,"Планируем музей");
        assertEquals(1L,chatService.history(member,trip,0,10).getTotalElements());
        var version=routeVersion(trip);
        tripAccess().removeMember(owner,trip,member);
        assertTrue(routeVersion(trip)>version);
        assertTrue(groups.forPlanning(owner,trip).isEmpty());
        assertTrue(inbox.inbox(member,false,50).isEmpty());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->groups.get(member,trip));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->inbox.read(member,trip,event.eventId()));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->chat.saveUserMessage(member,trip,null,"Поздно"));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->chatService.history(member,trip,0,10));
        joinTrip(owner,trip,member);
        assertNull(groups.get(member,trip).own());
        assertTrue(inbox.inbox(member,false,50).isEmpty());
        groups.save(member,trip,groupVote(null,List.of(ru.shturmanai.ai.TravelerPreferences.Category.NATURE),List.of()));
        tripAccess().leaveGroup(member,trip);
        assertTrue(groups.forPlanning(owner,trip).isEmpty());
    }

    @Test
    void sharedChatUsesGroupAggregateOnlyForRelevantRequests() {
        long owner=user(),member=user(),trip=trip(owner);
        joinTrip(owner,trip,member);
        groupInterests().save(member,trip,groupVote(null,List.of(ru.shturmanai.ai.TravelerPreferences.Category.PARKS),List.of()));
        var chat=app.getBean(ru.shturmanai.service.ChatStore.class);
        var msg=chat.saveUserMessage(member,trip,null,"Посоветуй прогулку");
        var request=chat.buildRequest(trip,null,msg.getContent(),msg.getId());
        assertEquals(1,request.groupInterests().contributors());
        assertTrue(request.groupInterests().categories().contains(new ru.shturmanai.ai.GroupTravelInterests.Tally(
                ru.shturmanai.ai.TravelerPreferences.Category.PARKS,1,0)));
        var expense=chat.saveUserMessage(member,trip,null,"Потратил 600 ₽ на обед");
        assertNull(chat.buildRequest(trip,null,expense.getContent(),expense.getId()).groupInterests());
    }

    private ru.shturmanai.service.catalog.PublicRouteService publicRoutes() {
        return app.getBean(ru.shturmanai.service.catalog.PublicRouteService.class);
    }
    private void catalogSetting(String key,String value) {
        jdbc.update("""
                INSERT INTO app_settings(key,value,value_type,version,updated_at)
                VALUES (?,?,'STRING',1,NOW()) ON CONFLICT(key) DO UPDATE SET value=excluded.value
                """,key,value);
    }
    private long catalogOperator() {long id=user();jdbc.update("UPDATE users SET role='OPS' WHERE id=?",id);return id;}
    private void enableCatalog() {catalogSetting("app.catalog.publication-enabled","true");}
    private long publicTrip(long owner) {
        long trip=trip(owner);
        long point=budgetPoint(trip);
        jdbc.update("""
                UPDATE route_points SET dgis_id=?,catalog_verified_at=NOW(),latitude=55.79,longitude=49.1,
                  name='Музей центра',description='PRIVATE_POINT_NOTE',address='PRIVATE_ADDRESS',
                  cost_estimate=1200,visit_price_quality='APPROXIMATE',visit_price_unit='PER_GROUP'
                WHERE id=?
                ""","verified-"+point,point);
        jdbc.update("UPDATE trips SET title='PRIVATE_TRIP_TITLE',interests='[\"PRIVATE_INTEREST\"]' WHERE id=?",trip);
        jdbc.update("UPDATE day_plans SET title='PRIVATE_DAY_TITLE',summary='PRIVATE_DAY_SUMMARY' WHERE trip_id=?",trip);
        return trip;
    }
    private ru.shturmanai.dto.request.PublishRouteRequest publishRequest(long trip,String title) {
        return new ru.shturmanai.dto.request.PublishRouteRequest(routeVersion(trip),title,"Поездка по культурным местам",
                List.of(ru.shturmanai.ai.TravelerPreferences.Category.MUSEUMS),true,true);
    }
    private ru.shturmanai.service.catalog.PublicRoute.Query publicQuery() {
        return new ru.shturmanai.service.catalog.PublicRoute.Query(null,null,null,null,null,null,null,null,null,null,null,
                ru.shturmanai.service.catalog.PublicRoute.Sort.NEWEST,0,20);
    }
    private java.util.UUID approvedPublicRoute(long owner,long trip,long operator,String title) {
        var service=publicRoutes();
        var id=service.submit(owner,trip,publishRequest(trip,title)).detail().card().id();
        service.decide(operator,id,ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null);
        return id;
    }

    @Test
    void publicCatalogDisabledUntilExplicitlyEnabledAndNoQuotaSpent() {
        long owner=user(),trip=publicTrip(owner);
        var service=publicRoutes();
        assertThrows(ru.shturmanai.exception.ExternalServiceException.class,()->service.submit(owner,trip,publishRequest(trip,"Культурный маршрут")));
        assertThrows(ru.shturmanai.exception.ExternalServiceException.class,()->service.list(null,publicQuery(),false));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM route_publications",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM usage_counters WHERE metric LIKE 'PUBLICATION%'",Integer.class));
    }

    @Test
    void publicationIsOwnerOnlyModeratedSnapshotAndContainsNoPrivateTripFields() {
        enableCatalog();
        long owner=user(),member=user(),other=user(),operator=catalogOperator(),trip=publicTrip(owner);
        joinTrip(owner,trip,member);
        var service=publicRoutes();
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.submit(member,trip,publishRequest(trip,"Чужой маршрут")));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.submit(other,trip,publishRequest(trip,"Чужой маршрут")));
        var request=publishRequest(trip,"Музеи Казани");
        var pending=service.submit(owner,trip,request);var id=pending.detail().card().id();
        assertEquals(ru.shturmanai.service.catalog.PublicRoute.Status.PENDING,pending.status());
        assertTrue(service.list(null,publicQuery(),false).content().isEmpty());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.detail(null,id));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.favorite(other,id));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.submit(owner,trip,request));
        assertEquals(1,service.reviewList(null,0,20).content().size());
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM usage_counters WHERE metric='PUBLICATION'",Integer.class));
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.decide(other,id,ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null));
        var approved=service.decide(operator,id,ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null);
        assertEquals(ru.shturmanai.service.catalog.PublicRoute.Status.PUBLISHED,approved.status());
        var detail=service.detail(null,id);
        String serialized=app.getBean(tools.jackson.databind.json.JsonMapper.class).writeValueAsString(detail);
        assertFalse(serialized.contains("PRIVATE_"));
        assertFalse(serialized.contains("2027-05-10"));assertFalse(serialized.contains("sourceTripId"));
        assertFalse(serialized.contains("ownerId"));assertFalse(serialized.contains("pointId"));
        assertTrue(serialized.contains("Музей центра"));assertEquals("Музеи Казани",detail.card().title());
        assertEquals(0,new java.math.BigDecimal("1200").compareTo(detail.card().estimatedBudgetPerPerson()));
        jdbc.update("UPDATE route_points SET name='Изменённое место' WHERE day_plan_id IN (SELECT id FROM day_plans WHERE trip_id=?)",trip);
        assertTrue(service.detail(null,id).days().getFirst().places().stream().anyMatch(p->p.name().equals("Музей центра")));
        service.decide(operator,id,ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null);
        assertEquals(1,jdbc.queryForObject("SELECT value FROM usage_counters WHERE subject_id=? AND metric='PUBLICATION' AND period_type='MONTH'",Integer.class,owner));
    }

    @Test
    void unknownBudgetAndPrivatePointsAreNotPublishedAsFree() {
        enableCatalog();long owner=user(),trip=publicTrip(owner);
        jdbc.update("UPDATE route_points SET cost_estimate=NULL,visit_price_quality='UNKNOWN',visit_price_unit='PER_GROUP' WHERE day_plan_id IN (SELECT id FROM day_plans WHERE trip_id=?)",trip);
        long day=dayIds(trip).getFirst();
        jdbc.update("""
                INSERT INTO route_points(day_plan_id,type,name,order_index,source,cost_source,currency,created_at,updated_at)
                VALUES (?,'CUSTOM','PRIVATE_HOME',2,'USER','ESTIMATE','RUB',NOW(),NOW())
                """,day);
        var pending=publicRoutes().submit(owner,trip,publishRequest(trip,"Музеи"));
        assertNull(pending.detail().card().estimatedBudgetPerPerson());
        assertEquals(1,pending.detail().days().getFirst().places().size());
        assertFalse(app.getBean(tools.jackson.databind.json.JsonMapper.class).writeValueAsString(pending.detail()).contains("PRIVATE_HOME"));
        long noVerified=trip(owner);budgetPoint(noVerified);
        assertThrows(BadRequestException.class,()->publicRoutes().submit(owner,noVerified,publishRequest(noVerified,"Нет объектов")));
    }

    @Test
    void catalogFiltersAndFavoritesRatingsAreScopedAndIdempotent() {
        enableCatalog();long owner=user(),other=user(),reader=user(),operator=catalogOperator(),trip=publicTrip(owner);
        var service=publicRoutes();
        var id=approvedPublicRoute(owner,trip,operator,"Музеи Казани");
        service.favorite(reader,id);service.favorite(reader,id);
        assertEquals(1,service.list(reader,publicQuery(),true).content().size());
        assertTrue(service.list(other,publicQuery(),true).content().isEmpty());
        assertTrue(service.detail(reader,id).card().favorite());assertFalse(service.detail(null,id).card().favorite());
        assertEquals(1L,service.detail(other,id).card().favoriteCount());
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.rate(owner,id,5));
        assertThrows(BadRequestException.class,()->service.rate(reader,id,6));
        service.rate(reader,id,3);service.rate(reader,id,5);service.rate(other,id,3);
        assertEquals(2L,service.detail(null,id).card().ratingCount());
        assertEquals(0,new java.math.BigDecimal("4.00").compareTo(service.detail(null,id).card().rating()));
        assertEquals(5,service.detail(reader,id).card().myRating());
        assertNull(service.detail(null,id).card().myRating());
        var filter=new ru.shturmanai.service.catalog.PublicRoute.Query("музеи","казань",2,2,new java.math.BigDecimal("1200"),
                ru.shturmanai.ai.TravelerPreferences.Category.MUSEUMS,ru.shturmanai.ai.Pace.MODERATE,
                ru.shturmanai.service.catalog.PublicRoute.Season.SPRING,ru.shturmanai.service.catalog.PublicRoute.GroupKind.SOLO,
                true,new java.math.BigDecimal("4"),ru.shturmanai.service.catalog.PublicRoute.Sort.RATING,0,1);
        assertEquals(id,service.list(null,filter,false).content().getFirst().id());
        var missing=new ru.shturmanai.service.catalog.PublicRoute.Query("%",null,null,null,null,null,null,null,null,null,null,null,0,20);
        assertTrue(service.list(null,missing,false).content().isEmpty());
        service.unfavorite(reader,id);service.unfavorite(reader,id);
        assertTrue(service.list(reader,publicQuery(),true).content().isEmpty());
    }

    @Test
    void publicationQuotaCountsSuccessfulApprovalPerUtcMonthNotDay() {
        enableCatalog();catalogSetting("app.quotas.publication-per-month","1");
        long owner=user(),operator=catalogOperator(),first=publicTrip(owner),second=publicTrip(owner);
        var service=publicRoutes();
        var id=approvedPublicRoute(owner,first,operator,"Первый маршрут");
        var pending=service.submit(owner,second,publishRequest(second,"Второй маршрут"));
        var denied=assertThrows(ru.shturmanai.exception.QuotaExceededException.class,()->service.decide(operator,pending.detail().card().id(),
                ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null));
        assertEquals(java.time.LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1).plusMonths(1),
                denied.getResetAtUtc().atZone(java.time.ZoneOffset.UTC).toLocalDate());
        assertEquals(ru.shturmanai.service.catalog.PublicRoute.Status.PENDING,service.own(owner,second).status());
        service.withdraw(owner,first,id);
        assertThrows(ru.shturmanai.exception.QuotaExceededException.class,()->service.decide(operator,pending.detail().card().id(),
                ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null));
        var limits=app.getBean(QuotaService.class).stateOf(owner,ru.shturmanai.service.quota.QuotaType.PUBLICATION);
        assertEquals(0,limits.limitDay());assertEquals(1,limits.usedMonth());assertEquals(0,limits.remainingMonth());
    }

    @Test
    void parallelApprovalOfSameSnapshotConsumesOnlyOnePublication() throws Exception {
        enableCatalog();long owner=user(),operator=catalogOperator(),trip=publicTrip(owner);
        var service=publicRoutes();
        var id=service.submit(owner,trip,publishRequest(trip,"Одно одобрение")).detail().card().id();
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<ru.shturmanai.service.catalog.PublicRoute.Submission> action=()->{
                barrier.await(10,TimeUnit.SECONDS);
                return service.decide(operator,id,ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null);
            };
            var first=pool.submit(action);var second=pool.submit(action);
            assertEquals(ru.shturmanai.service.catalog.PublicRoute.Status.PUBLISHED,first.get(15,TimeUnit.SECONDS).status());
            assertEquals(ru.shturmanai.service.catalog.PublicRoute.Status.PUBLISHED,second.get(15,TimeUnit.SECONDS).status());
        }
        assertEquals(1,jdbc.queryForObject("SELECT value FROM usage_counters WHERE subject_id=? AND metric='PUBLICATION' AND period_type='MONTH'",Integer.class,owner));
    }

    @Test
    void rejectionAndWithdrawalHidePublicRouteAndCascadeInteractions() {
        enableCatalog();long owner=user(),reader=user(),operator=catalogOperator(),trip=publicTrip(owner);
        var service=publicRoutes();
        var id=approvedPublicRoute(owner,trip,operator,"Музеи");
        service.favorite(reader,id);service.rate(reader,id,4);
        service.decide(operator,id,ru.shturmanai.service.catalog.PublicRoute.Action.REJECT,
                ru.shturmanai.service.catalog.PublicRoute.Reason.PERSONAL_DATA);
        assertTrue(service.list(reader,publicQuery(),true).content().isEmpty());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.detail(null,id));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.decide(operator,id,
                ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null));
        catalogSetting("app.catalog.publication-enabled","false");
        service.withdraw(owner,trip,id);
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM route_publication_favorites",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM route_publication_ratings",Integer.class));
        enableCatalog();var newId=approvedPublicRoute(owner,trip,operator,"Новый маршрут");
        assertNotEquals(id,newId);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.withdraw(owner,trip,id));
        jdbc.update("DELETE FROM trips WHERE id=?",trip);
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.detail(null,newId));
    }

    @Test
    void submissionQuotaAndStaleVersionDoNotCreateDuplicateOrInvalidPublications() {
        enableCatalog();catalogSetting("app.quotas.publication-submissions-per-day","1");
        long owner=user(),first=publicTrip(owner),second=publicTrip(owner);
        var service=publicRoutes();
        var stale=publishRequest(first,"Музеи");
        jdbc.update("UPDATE trips SET version=version+1 WHERE id=?",first);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.submit(owner,first,stale));
        var id=service.submit(owner,first,publishRequest(first,"Первый маршрут")).detail().card().id();
        service.withdraw(owner,first,id);
        assertThrows(ru.shturmanai.exception.QuotaExceededException.class,()->service.submit(owner,second,publishRequest(second,"Второй маршрут")));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM route_publications",Integer.class));
    }

    @Test
    void catalogIsPublicOnlyForReadsAndOpsEndpointsStayRestricted() throws Exception {
        enableCatalog();long owner=account(),operator=catalogOperator(),trip=publicTrip(owner);
        var id=approvedPublicRoute(owner,trip,operator,"Музеи");
        var auth=app.getBean(AuthService.class);
        String token=auth.login(new LoginRequest(email(owner),"OldPass123")).accessToken();
        try(var client=HttpClient.newHttpClient()) {
            assertEquals(200,http(client,"GET","/api/v1/public-routes",null,null,null,null).statusCode());
            assertEquals(400,http(client,"GET","/api/v1/public-routes?sort=INVALID",null,null,null,null).statusCode());
            assertEquals(200,http(client,"GET","/api/v1/public-routes/"+id,null,null,null,null).statusCode());
            assertEquals(401,http(client,"PUT","/api/v1/public-routes/"+id+"/favorite",null,null,null,null).statusCode());
            assertEquals(401,http(client,"GET","/api/v1/users/me/favorite-routes",null,null,null,null).statusCode());
            assertEquals(403,http(client,"GET","/api/v1/ops/route-publications",null,null,null,token).statusCode());
            assertEquals(401,http(client,"POST","/api/v1/public-routes/"+id+"/copy","{}",null,null,null).statusCode());
            assertEquals(401,http(client,"POST","/api/v1/public-routes/"+id+"/reports","{}",null,null,null).statusCode());
            assertEquals(401,http(client,"GET","/api/v1/public-routes/"+id+"/my-report",null,null,null,null).statusCode());
            assertEquals(403,http(client,"GET","/api/v1/ops/route-publication-reports",null,null,null,token).statusCode());
        }
    }

    @Test
    void anonymousDemoHttpIsSeparateFromRealTripsAndPaidOperations() throws Exception {
        var mapper=app.getBean(tools.jackson.databind.json.JsonMapper.class);
        var tables=List.of("users","trips","day_plans","route_points","chat_messages","expenses",
                "ai_generation_jobs","usage_counters","provider_usage","idempotency_records");
        var before=new LinkedHashMap<String,Integer>();
        for(String table:tables) before.put(table,jdbc.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));
        try(var client=HttpClient.newHttpClient()) {
            var catalog=http(client,"GET","/api/v1/demo/templates",null,null,null,null);
            assertEquals(200,catalog.statusCode());
            assertTrue(json(catalog.body()).path("demo").asBoolean());
            assertTrue(json(catalog.body()).path("enabled").asBoolean());
            assertEquals(5,json(catalog.body()).path("templates").size());
            // Даже ошибочно переданный Bearer не связывает демо с настоящей сессией.
            var route=http(client,"GET","/api/v1/demo/templates/moscow",null,null,null,"not-a-real-jwt");
            assertEquals(200,route.statusCode());
            assertTrue(route.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
            var view=json(route.body());
            assertEquals(3,view.path("days").size());
            var state=view.path("state");
            var action=mapper.writeValueAsString(Map.of("state",state,"action","SET_BUDGET","budgetRub",100));
            var changed=http(client,"POST","/api/v1/demo/action",action,null,null,null);
            assertEquals(200,changed.statusCode());
            var changedView=json(changed.body());
            assertEquals(100,changedView.path("budget").path("limitRub").asInt());
            assertTrue(changedView.path("budget").path("overBudget").asBoolean());
            var chat=mapper.writeValueAsString(Map.of("state",changedView.path("state"),"message","Дождь на день 1"));
            var answered=http(client,"POST","/api/v1/demo/chat",chat,null,null,null);
            assertEquals(200,answered.statusCode());
            assertEquals(1,json(answered.body()).path("view").path("rainPreview").path("dayNumber").asInt());
            var foreign=mapper.writeValueAsString(Map.of("state",state,"action","REPLACE_POINT","pointId","demo-spb-d1-p1"));
            assertEquals(400,http(client,"POST","/api/v1/demo/action",foreign,null,null,null).statusCode());
            assertEquals(400,http(client,"POST","/api/v1/demo/chat","{}",null,null,null).statusCode());
            assertEquals(413,http(client,"POST","/api/v1/demo/chat","x".repeat(17*1024),null,null,null).statusCode());
            assertEquals(404,http(client,"GET","/api/v1/demo/templates/unknown",null,null,null,null).statusCode());
            assertEquals(401,http(client,"GET","/api/v1/trips",null,null,null,null).statusCode());
            assertEquals(401,http(client,"POST","/api/v1/trips",action,null,null,null).statusCode());
            assertEquals(view.path("state"),json(http(client,"GET","/api/v1/demo/templates/moscow",null,null,null,null).body()).path("state"));
        }
        for(var entry:before.entrySet())
            assertEquals(entry.getValue(),jdbc.queryForObject("SELECT count(*)::int FROM "+entry.getKey(),Integer.class),entry.getKey());
    }

    private ru.shturmanai.ai.PlannerProfile.Parameters rankingProfile() {
        var base=ru.shturmanai.ai.PlannerProfile.DEFAULT.parameters();
        return new ru.shturmanai.ai.PlannerProfile.Parameters(
                new ru.shturmanai.ai.PlannerProfile.Weights(100,0,0,0,0,0,0,0),
                12,ru.shturmanai.ai.PlannerProfile.ReviewNormalization.LINEAR_MAX,
                new ru.shturmanai.ai.PlannerProfile.Limits(4,25,25),base.moderate(),base.intense());
    }

    @Test
    void plannerProfileUpdateRollbackAndJobSnapshotAreAtomic() {
        var profiles=app.getBean(ru.shturmanai.service.PlannerProfileService.class);
        long operator=catalogOperator(),owner=user(),firstTrip=trip(owner),otherTrip=trip(owner);
        jdbc.update("UPDATE trips SET pace='SLOW' WHERE id IN (?,?)",firstTrip,otherTrip);
        assertEquals(ru.shturmanai.ai.PlannerProfile.DEFAULT,profiles.current());
        String firstKey=key();
        var first=enqueue(owner,firstTrip,firstKey);
        assertEquals(1L,first.plannerProfileVersion());
        var changed=profiles.change(operator,1,rankingProfile(),"Калибровка");
        assertEquals(2L,changed.profile().version());
        assertThrows(ru.shturmanai.exception.ConflictException.class,
                ()->profiles.change(operator,1,rankingProfile(),"Устаревшая версия"));
        assertEquals(first,enqueue(owner,firstTrip,firstKey));
        var second=enqueue(owner,otherTrip,key());
        assertEquals(2L,second.plannerProfileVersion());
        var mapper=app.getBean(tools.jackson.databind.json.JsonMapper.class);
        var storedFirst=mapper.readValue(jobs.getOwned(owner,first.jobId()).getRequestPayload(),
                ru.shturmanai.ai.RouteGenerationRequest.class);
        var storedSecond=mapper.readValue(jobs.getOwned(owner,second.jobId()).getRequestPayload(),
                ru.shturmanai.ai.RouteGenerationRequest.class);
        assertEquals(1L,storedFirst.plannerProfile().version());
        assertEquals(5,storedFirst.preferences().pacePolicy().maxPointsPerDay());
        assertEquals(2L,storedSecond.plannerProfile().version());
        assertEquals(4,storedSecond.preferences().pacePolicy().maxPointsPerDay());
        assertEquals(rankingProfile(),storedSecond.plannerProfile().parameters());
        var restored=profiles.rollback(operator,2,1,"Возврат к базовому профилю");
        assertEquals(3L,restored.profile().version());
        assertEquals(1L,restored.rollbackOf());
        assertEquals(ru.shturmanai.ai.PlannerProfile.DEFAULT.parameters(),restored.profile().parameters());
        assertEquals(3,profiles.history().size());
        assertEquals(2L,jobs.getOwned(owner,second.jobId()).getPlannerProfileVersion());
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM audit_events WHERE event_type='PLANNER_PROFILE_ROLLED_BACK' AND entity_id='3'",Integer.class));
    }

    @Test
    void concurrentPlannerProfileUpdatesRejectStaleRevision() throws Exception {
        var profiles=app.getBean(ru.shturmanai.service.PlannerProfileService.class);
        long operator=catalogOperator();
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> attempt=()->{
                barrier.await(10,TimeUnit.SECONDS);
                try {profiles.change(operator,1,rankingProfile(),"Калибровка");return true;}
                catch(ru.shturmanai.exception.ConflictException ex) {return false;}
            };
            var one=pool.submit(attempt);var two=pool.submit(attempt);
            assertNotEquals(one.get(15,TimeUnit.SECONDS),two.get(15,TimeUnit.SECONDS));
        }
        assertEquals(2,profiles.history().size());
        assertEquals(2L,profiles.current().version());
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                ()->jdbc.update("UPDATE planner_profiles SET interests=25 WHERE version=2"));
    }

    @Test
    void plannerProfileHttpIsOpsOnlyAndValidatesWholeProfile() throws Exception {
        long regular=account(),operator=account();
        String secret="JBSWY3DPEHPK3PXP";
        jdbc.update("UPDATE users SET role='OPS',ops_totp_secret=? WHERE id=?",secret,operator);
        var auth=app.getBean(AuthService.class);
        String regularToken=auth.login(new LoginRequest(email(regular),"OldPass123")).accessToken();
        String opsToken=auth.login(new LoginRequest(email(operator),"OldPass123")).accessToken();
        String path="/api/v1/ops/planner-profile";
        try(var client=HttpClient.newHttpClient()) {
            assertEquals(401,http(client,"GET",path,null,null,null,null).statusCode());
            assertEquals(403,http(client,"GET",path,null,null,null,regularToken).statusCode());
            assertEquals(401,http(client,"GET",path,null,null,null,opsToken).statusCode());
            String url="http://127.0.0.1:"+app.getEnvironment().getRequiredProperty("local.server.port")+path;
            var totp=app.getBean(ru.shturmanai.security.TotpService.class);
            String code=totp.generate(secret,java.time.Instant.now().getEpochSecond()/30);
            var current=client.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization","Bearer "+opsToken)
                    .header("X-OPS-TOTP",code).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,current.statusCode());
            assertEquals(1L,json(current.body()).path("profile").path("version").asLong());
            var mapper=app.getBean(tools.jackson.databind.json.JsonMapper.class);
            String valid=mapper.writeValueAsString(Map.of("parameters",rankingProfile(),"expectedVersion",1,"reason","Test"));
            String invalid=valid.replace("\"interests\":100","\"interests\":99");
            var bad=client.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization","Bearer "+opsToken)
                    .header("X-OPS-TOTP",totp.generate(secret,java.time.Instant.now().getEpochSecond()/30))
                    .header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(invalid)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400,bad.statusCode(),bad.body());
            var good=client.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization","Bearer "+opsToken)
                    .header("X-OPS-TOTP",totp.generate(secret,java.time.Instant.now().getEpochSecond()/30))
                    .header("Content-Type","application/json").PUT(HttpRequest.BodyPublishers.ofString(valid)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200,good.statusCode(),good.body());
            assertEquals(2L,json(good.body()).path("profile").path("version").asLong());
        }
    }

    @Test
    void opsSettingsVersionsRollbackAndAuditAreAtomic() {
        long operator=catalogOperator();
        var ops=app.getBean(ru.shturmanai.service.OpsService.class);
        String key="app.provider-budget.operation.dgis-geocoder.month.money-kopecks";
        var first=ops.setSetting(operator,key,"100","Начальный лимит",0L);
        assertEquals(1L,first.getVersion());assertNotNull(first.getUpdatedAt());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->ops.setSetting(operator,key,"200","Устаревший запрос",0L));
        var second=ops.setSetting(operator,key,"200","Новый лимит",1L);
        assertEquals(2L,second.getVersion());
        var restored=ops.rollback(operator,key,1,"Откат проверенного лимита",2L);
        assertEquals(3L,restored.getVersion());assertEquals("100",restored.getValue());
        assertEquals(3,ops.settingHistory(key).size());
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM audit_events WHERE event_type='SETTING_ROLLED_BACK' AND entity_id=?",Integer.class,key));
        assertEquals(3,jdbc.queryForObject("SELECT count(*)::int FROM app_settings_history WHERE key=?",Integer.class,key));
        assertThrows(BadRequestException.class,()->ops.setSetting(operator,"app.jwt.secret","PRIVATE_SECRET","Причина",0L));
        assertThrows(BadRequestException.class,()->ops.settingHistory("app.jwt.secret"));
        assertFalse(ops.settingCatalog().stream().anyMatch(row->"app.jwt.secret".equals(row.get("key"))));
    }

    @Test
    void concurrentOpsSettingWritesRejectStaleRevision() throws Exception {
        long operator=catalogOperator();var ops=app.getBean(ru.shturmanai.service.OpsService.class);
        String key="app.quotas.publication-per-month";
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            java.util.function.Function<String,Callable<Boolean>> task=value->()-> {
                barrier.await(10,TimeUnit.SECONDS);
                try {ops.setSetting(operator,key,value,"Согласованный предел",0L);return true;}
                catch(ru.shturmanai.exception.ConflictException ex) {return false;}
            };
            var one=pool.submit(task.apply("3"));var two=pool.submit(task.apply("4"));
            assertNotEquals(one.get(15,TimeUnit.SECONDS),two.get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM app_settings_history WHERE key=?",Integer.class,key));
    }

    @Test
    void opsMissingAndChangedSwitchCannotBeAccidentallyEnabled() {
        long operator=catalogOperator();var ops=app.getBean(ru.shturmanai.service.OpsService.class);
        var service=ru.shturmanai.entity.ServiceSwitch.Service.AI;
        long version=jdbc.queryForObject("SELECT version FROM service_switches WHERE service='AI'",Long.class);
        assertThrows(BadRequestException.class,()->ops.setSwitch(operator,service,false,"",version));
        var stopped=ops.setSwitch(operator,service,false,"Аварийная остановка",version);
        assertFalse(stopped.isEnabled());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->ops.setSwitch(operator,service,true,"Устаревшее решение",version));
        ops.setSwitch(operator,service,true,"Восстановлено",stopped.getVersion());
    }

    @Test
    void opsOverviewAggregatesWindowQueueAndProviderLedgerWithoutPersonalData() {
        long owner=user(),first=trip(owner),second=trip(owner),third=trip(owner);
        var clock=LocalDateTime.now(ZoneOffset.UTC).minusMinutes(20);
        jdbc.update("INSERT INTO ai_generation_jobs(trip_id,status,created_at) VALUES(?,'PENDING',?)",first,clock);
        jdbc.update("INSERT INTO ai_generation_jobs(trip_id,status,created_at,started_at) VALUES(?,'RUNNING',?,?)",second,clock,clock.plusSeconds(10));
        jdbc.update("""
                INSERT INTO ai_generation_jobs(trip_id,status,created_at,started_at,finished_at,selection_mode,response_payload)
                VALUES(?,'SUCCEEDED',?,?,?,'AI','PRIVATE_PROMPT')
                """,third,clock,clock.plusSeconds(15),clock.plusSeconds(45));
        jdbc.update("""
                INSERT INTO provider_usage(id,provider,operation,user_id,status,bound_kopecks,accounted_kopecks,tariff_reference,created_at,updated_at)
                VALUES(?,'DGIS','DGIS_PLACES',?,'PENDING_RECONCILIATION',100,100,'PRIVATE_TARIFF',?,?)
                """,UUID.randomUUID(),owner,clock.atOffset(ZoneOffset.UTC),clock.atOffset(ZoneOffset.UTC));
        var overview=app.getBean(ru.shturmanai.service.OpsOverviewService.class).overview(1);
        assertEquals(1L,overview.accounts().total());assertEquals(3L,overview.trips().total());
        assertEquals(1L,overview.queue().pending());assertEquals(1L,overview.queue().running());
        assertEquals(1L,overview.queue().overduePending());assertEquals(1L,overview.queue().overdueRunning());
        assertTrue(overview.alerts().contains("QUEUE_OVERDUE"));assertTrue(overview.alerts().contains("QUEUE_POLLING_DISABLED"));
        assertEquals(Long.valueOf(1),overview.jobs().finishedByStatus().get("SUCCEEDED"));
        assertEquals(Double.valueOf(30),overview.jobs().meanExecutionSeconds());
        assertEquals(Double.valueOf(15),overview.jobs().meanWaitSeconds());
        assertEquals(1L,overview.unresolvedProviderCalls());
        assertEquals(1,overview.providerUsage().size());
        assertEquals(0,new java.math.BigDecimal("100").compareTo(overview.providerUsage().getFirst().accountedKopecks()));
        String json=app.getBean(tools.jackson.databind.json.JsonMapper.class).writeValueAsString(overview);
        assertFalse(json.contains("PRIVATE_PROMPT"));assertFalse(json.contains("PRIVATE_TARIFF"));
    }

    @Test
    void opsMonitoringRequiresJwtRoleAndTotpButHealthIsPublic() throws Exception {
        long regular=account(),operator=account();
        String secret="JBSWY3DPEHPK3PXP";
        jdbc.update("UPDATE users SET role='OPS',ops_totp_secret=? WHERE id=?",secret,operator);
        var auth=app.getBean(AuthService.class);
        String regularToken=auth.login(new LoginRequest(email(regular),"OldPass123")).accessToken();
        String opsToken=auth.login(new LoginRequest(email(operator),"OldPass123")).accessToken();
        try(var client=HttpClient.newHttpClient()) {
            assertEquals(200,http(client,"GET","/api/live",null,null,null,null).statusCode());
            assertEquals(200,http(client,"GET","/api/ping",null,null,null,null).statusCode());
            assertEquals(401,http(client,"GET","/api/v1/ops/overview",null,null,null,null).statusCode());
            assertEquals(403,http(client,"GET","/api/v1/ops/overview",null,null,null,regularToken).statusCode());
            assertEquals(401,http(client,"GET","/api/v1/ops/overview",null,null,null,opsToken).statusCode());
            assertEquals(403,http(client,"GET","/actuator/health",null,null,null,regularToken).statusCode());
            String url="http://127.0.0.1:"+app.getEnvironment().getRequiredProperty("local.server.port")+"/api/v1/ops/overview?days=1";
            String code=app.getBean(ru.shturmanai.security.TotpService.class).generate(secret,java.time.Instant.now().getEpochSecond()/30);
            var request=HttpRequest.newBuilder(URI.create(url)).header("Authorization","Bearer "+opsToken).header("X-OPS-TOTP",code).GET().build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofString());
            assertEquals(200,response.statusCode(),response.body());
            assertEquals(1,json(response.body()).path("days").asInt());
            String requestId=response.headers().firstValue("X-Request-ID").orElseThrow();
            assertEquals(UUID.fromString(requestId).toString(),requestId);
            String key="app.quotas.publication-per-month";
            String mutationUrl=url.substring(0,url.indexOf("/overview"))+"/settings/"+key;
            String freshCode=app.getBean(ru.shturmanai.security.TotpService.class).generate(secret,java.time.Instant.now().getEpochSecond()/30);
            var change=HttpRequest.newBuilder(URI.create(mutationUrl))
                    .header("Authorization","Bearer "+opsToken).header("X-OPS-TOTP",freshCode)
                    .header("X-Request-ID","untrusted-value").header("Content-Type","application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString("{\"value\":\"4\",\"reason\":\"Staging test\",\"expectedVersion\":0}")).build();
            var changed=client.send(change,HttpResponse.BodyHandlers.ofString());
            assertEquals(200,changed.statusCode(),changed.body());
            String changeId=changed.headers().firstValue("X-Request-ID").orElseThrow();
            assertNotEquals(requestId,changeId);assertNotEquals("untrusted-value",changeId);
            assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM audit_events WHERE entity_id=? AND event_type='SETTING_CHANGED' AND correlation_id=?",Integer.class,key,changeId));
        }
    }

    private ru.shturmanai.service.catalog.PublicationTemplateService templates() {
        return app.getBean(ru.shturmanai.service.catalog.PublicationTemplateService.class);
    }
    private ru.shturmanai.service.catalog.PublicationReportService reports() {
        return app.getBean(ru.shturmanai.service.catalog.PublicationReportService.class);
    }
    private ru.shturmanai.service.catalog.PublicationTemplateService.CopyRequest copyRequest(String title) {
        return new ru.shturmanai.service.catalog.PublicationTemplateService.CopyRequest(title,LocalDate.of(2027,6,1),
                LocalDate.of(2027,6,3),new java.math.BigDecimal("24000"),2,1,null,null,"WALK",false,8);
    }
    private ru.shturmanai.service.catalog.PublicationTemplateService.AdaptRequest adaptRequest(long version,List<String> ids) {
        return new ru.shturmanai.service.catalog.PublicationTemplateService.AdaptRequest(version,ids,LocalTime.of(12,0),
                LocalTime.of(15,0),false,null,false);
    }

    @Test
    void copyUsesImmutableSnapshotAndOwnParametersWithoutPaidCalls() {
        enableCatalog();long author=user(),reader=user(),operator=catalogOperator(),original=publicTrip(author);
        var id=approvedPublicRoute(author,original,operator,"Путеводитель");
        var expected=publicRoutes().detail(null,id).days();
        jdbc.update("UPDATE trips SET city='Другой город',city_latitude=42,city_longitude=43,city_timezone='Europe/Samara' WHERE id=?",original);
        var request=copyRequest("Моя поездка");
        String key=key();var copied=templates().copy(reader,id,request,key);
        assertEquals(copied,templates().copy(reader,id,request,key));
        assertThrows(IdempotencyException.class,()->templates().copy(reader,id,copyRequest("Другие даты"),key));
        var trip=app.getBean(ru.shturmanai.service.TripService.class).requireOwner(reader,copied.tripId());
        assertEquals("Казань",trip.getCity());
        assertEquals(0,new java.math.BigDecimal("55.79").compareTo(trip.getCityLatitude()));
        assertEquals("Europe/Moscow",trip.getCityTimezone());
        assertEquals("Моя поездка",trip.getTitle());assertEquals(request.startDate(),trip.getStartDate());
        assertEquals(request.endDate(),trip.getEndDate());assertEquals(3,trip.getPeopleCount());
        assertEquals(0,request.budget().compareTo(trip.getBudget()));
        assertEquals(ru.shturmanai.entity.TripStatus.DRAFT,trip.getStatus());
        assertEquals(routeVersion(copied.tripId()),copied.routeVersion());
        assertEquals(expected,templates().template(reader,copied.tripId()).days());
        String snapshot=app.getBean(tools.jackson.databind.json.JsonMapper.class).writeValueAsString(templates().template(reader,copied.tripId()));
        assertFalse(snapshot.contains("PRIVATE_"));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM day_plans WHERE trip_id=?",Integer.class,copied.tripId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM ai_generation_jobs WHERE trip_id=?",Integer.class,copied.tripId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM provider_usage",Integer.class));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->templates().template(author,copied.tripId()));
        publicRoutes().withdraw(author,original,id);
        assertEquals(expected,templates().template(reader,copied.tripId()).days());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->templates().copy(reader,id,request,key()));
        assertEquals(copied,templates().copy(reader,id,request,key));
    }

    @Test
    void copyRejectsPendingDisabledAndLegacyWithoutGeoAndEnforcesTripLimit() {
        enableCatalog();long author=user(),reader=user(),operator=catalogOperator(),original=publicTrip(author);
        var request=copyRequest("Путешествие");
        var id=publicRoutes().submit(author,original,publishRequest(original,"Музеи")).detail().card().id();
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->templates().copy(reader,id,request,key()));
        publicRoutes().decide(operator,id,ru.shturmanai.service.catalog.PublicRoute.Action.APPROVE,null);
        catalogSetting("app.catalog.publication-enabled","false");
        assertThrows(ru.shturmanai.exception.ExternalServiceException.class,()->templates().copy(reader,id,request,key()));
        enableCatalog();
        jdbc.update("UPDATE route_publications SET city_latitude=NULL,city_longitude=NULL,city_timezone=NULL WHERE id=?",id);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->templates().copy(reader,id,request,key()));
        jdbc.update("UPDATE route_publications SET city_latitude=55.79,city_longitude=49.1,city_timezone='Europe/Moscow' WHERE id=?",id);
        for(int n=0;n<5;n++) trip(reader);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->templates().copy(reader,id,request,key()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM trip_publication_templates",Integer.class));
    }

    @Test
    void concurrentCopiesCannotExceedActiveTripLimit() throws Exception {
        enableCatalog();long author=user(),reader=user(),operator=catalogOperator(),original=publicTrip(author);
        var id=approvedPublicRoute(author,original,operator,"Музеи");
        var secondId=approvedPublicRoute(author,publicTrip(author),operator,"Парки");
        for(int n=0;n<4;n++) trip(reader);
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            java.util.function.Function<UUID,Callable<Boolean>> attempt=publicationId->()->{
                barrier.await(10,TimeUnit.SECONDS);
                try {templates().copy(reader,publicationId,copyRequest("Моя поездка"),key());return true;}
                catch(ru.shturmanai.exception.ConflictException e) {return false;}
            };
            var first=pool.submit(attempt.apply(id));var second=pool.submit(attempt.apply(secondId));
            assertNotEquals(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
        }
        assertEquals(5,jdbc.queryForObject("SELECT count(*)::int FROM trips WHERE owner_id=?",Integer.class,reader));
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM trip_publication_templates",Integer.class));
    }

    @Test
    void adaptationRequiresCurrentVersionAndSelectedPlacesUsesFullQueueAndSurvivesWithdrawal() {
        enableCatalog();long author=user(),reader=user(),operator=catalogOperator(),original=publicTrip(author);
        var id=approvedPublicRoute(author,original,operator,"Музеи");
        var copy=templates().copy(reader,id,copyRequest("Моя поездка"),key());
        String place=templates().template(reader,copy.tripId()).days().getFirst().places().getFirst().dgisId();
        assertThrows(BadRequestException.class,()->templates().adapt(reader,copy.tripId(),adaptRequest(copy.routeVersion(),List.of("foreign")),key()));
        assertThrows(BadRequestException.class,()->templates().adapt(reader,copy.tripId(),adaptRequest(copy.routeVersion(),List.of()),key()));
        assertThrows(RouteChangedException.class,()->templates().adapt(reader,copy.tripId(),adaptRequest(copy.routeVersion()+1,List.of(place)),key()));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->templates().adapt(author,copy.tripId(),adaptRequest(copy.routeVersion(),List.of(place)),key()));
        publicRoutes().withdraw(author,original,id);catalogSetting("app.catalog.publication-enabled","false");
        var request=adaptRequest(copy.routeVersion(),List.of(place));
        String key=key();var job=templates().adapt(reader,copy.tripId(),request,key);
        assertEquals(job.jobId(),templates().adapt(reader,copy.tripId(),request,key).jobId());
        var payload=app.getBean(tools.jackson.databind.json.JsonMapper.class).readValue(
                jobs.getOwned(reader,job.jobId()).getRequestPayload(),ru.shturmanai.ai.RouteGenerationRequest.class);
        assertEquals(List.of(place),payload.constraints().requiredIds());
        assertEquals(LocalDate.of(2027,6,1),payload.startDate());assertEquals(LocalDate.of(2027,6,3),payload.endDate());
        assertEquals(LocalTime.of(12,0),payload.constraints().arrivalTime());
        assertEquals(AiJobStatus.PENDING,jobs.getOwned(reader,job.jobId()).getStatus());
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM ai_generation_jobs WHERE trip_id=?",Integer.class,copy.tripId()));
    }

    @Test
    void adaptationCannotUseTemplateForChangedCity() {
        enableCatalog();long author=user(),reader=user(),operator=catalogOperator(),original=publicTrip(author);
        var id=approvedPublicRoute(author,original,operator,"Музеи");
        var copy=templates().copy(reader,id,copyRequest("Моя поездка"),key());
        String place=templates().template(reader,copy.tripId()).days().getFirst().places().getFirst().dgisId();
        jdbc.update("UPDATE trips SET city='Самара',version=version+1 WHERE id=?",copy.tripId());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->templates().adapt(reader,copy.tripId(),
                adaptRequest(routeVersion(copy.tripId()),List.of(place)),key()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM ai_generation_jobs WHERE trip_id=?",Integer.class,copy.tripId()));
    }

    @Test
    void reportsArePrivateUniqueAndOnlyOperatorCanHidePublication() {
        enableCatalog();long author=user(),reader=user(),other=user(),operator=catalogOperator(),original=publicTrip(author);
        var id=approvedPublicRoute(author,original,operator,"Музеи");
        var request=new ru.shturmanai.service.catalog.PublicationReportService.Request(
                ru.shturmanai.service.catalog.PublicRoute.Reason.INACCURATE,"PRIVATE_REPORT_DETAIL");
        var report=reports().submit(reader,id,request);
        assertEquals(report,reports().submit(reader,id,request));
        assertEquals(report,reports().own(reader,id));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->reports().own(author,id));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->reports().own(other,id));
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->reports().submit(author,id,request));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->reports().submit(reader,id,
                new ru.shturmanai.service.catalog.PublicationReportService.Request(request.reason(),"Новый текст")));
        var decision=ru.shturmanai.service.catalog.PublicationReportService.Decision.HIDE;
        var open=ru.shturmanai.service.catalog.PublicationReportService.ReportStatus.OPEN;
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->reports().list(author,open,0,20));
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->reports().decide(author,report.id(),decision));
        assertEquals(1,reports().list(operator,open,0,20).content().size());
        assertFalse(app.getBean(tools.jackson.databind.json.JsonMapper.class).writeValueAsString(publicRoutes().detail(null,id)).contains("PRIVATE_REPORT_DETAIL"));
        assertEquals(ru.shturmanai.service.catalog.PublicationReportService.ReportStatus.HIDDEN,reports().decide(operator,report.id(),decision).status());
        assertEquals(reports().own(reader,id),reports().decide(operator,report.id(),decision));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->publicRoutes().detail(null,id));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->templates().copy(other,id,copyRequest("Копия"),key()));
        publicRoutes().withdraw(author,original,id);
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->reports().own(reader,id));
    }

    @Test
    void reportQuotaAndDismissalDoNotHidePublication() {
        enableCatalog();catalogSetting("app.quotas.publication-reports-per-day","1");
        long author=user(),reader=user(),operator=catalogOperator(),first=publicTrip(author),second=publicTrip(author);
        var id=approvedPublicRoute(author,first,operator,"Первый");
        var another=approvedPublicRoute(author,second,operator,"Второй");
        var request=new ru.shturmanai.service.catalog.PublicationReportService.Request(
                ru.shturmanai.service.catalog.PublicRoute.Reason.OTHER,null);
        var report=reports().submit(reader,id,request);
        assertEquals(report,reports().submit(reader,id,request));
        assertThrows(QuotaExceededException.class,()->reports().submit(reader,another,request));
        assertEquals(1,app.getBean(QuotaService.class).stateOf(reader,QuotaType.PUBLICATION_REPORT).usedDay());
        var decision=ru.shturmanai.service.catalog.PublicationReportService.Decision.DISMISS;
        assertEquals(ru.shturmanai.service.catalog.PublicationReportService.ReportStatus.DISMISSED,reports().decide(operator,report.id(),decision).status());
        assertEquals(id,publicRoutes().detail(null,id).card().id());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->reports().decide(operator,report.id(),
                ru.shturmanai.service.catalog.PublicationReportService.Decision.HIDE));
    }

    @Test
    void reportRetriesConcurrentOnlyChargeOnce() throws Exception {
        enableCatalog();long author=user(),reader=user(),operator=catalogOperator(),original=publicTrip(author);
        var id=approvedPublicRoute(author,original,operator,"Музеи");
        var request=new ru.shturmanai.service.catalog.PublicationReportService.Request(
                ru.shturmanai.service.catalog.PublicRoute.Reason.RIGHTS,"Источник не подтверждён");
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<ru.shturmanai.service.catalog.PublicationReportService.Report> attempt=()->{
                barrier.await(10,TimeUnit.SECONDS);return reports().submit(reader,id,request);
            };
            var first=pool.submit(attempt);var second=pool.submit(attempt);
            assertEquals(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM route_publication_reports",Integer.class));
        assertEquals(1,app.getBean(QuotaService.class).stateOf(reader,QuotaType.PUBLICATION_REPORT).usedDay());
    }

    private ru.shturmanai.service.BudgetOptimizationService optimization() {
        return app.getBean(ru.shturmanai.service.BudgetOptimizationService.class);
    }
    private long[] optimizationRoute(long trip) {
        LocalDate date=LocalDate.now(java.time.ZoneId.of("Europe/Moscow")).plusDays(3);
        jdbc.update("UPDATE trips SET start_date=?,end_date=?,budget=1000 WHERE id=?",date,date.plusDays(1),trip);
        long day=jdbc.queryForObject("INSERT INTO day_plans(trip_id,day_number,date,title,summary,created_at,updated_at) VALUES (?,1,?,'Музеи','Два музея',NOW(),NOW()) RETURNING id",Long.class,trip,date);
        long[] result=new long[2];
        for(int i=0;i<2;i++) {
            result[i]=jdbc.queryForObject("""
                    INSERT INTO route_points(day_plan_id,type,name,order_index,source,dgis_id,catalog_verified_at,
                    start_time,end_time,latitude,longitude,cost_estimate,cost_source,currency,visit_price_quality,
                    visit_price_unit,visit_price_reference,visit_price_checked_on,created_at,updated_at)
                    VALUES(?,'ATTRACTION',?,?,'SERVER',?,NOW(),?,?,55.79,49.10,?,'MANUAL','RUB','CONFIRMED',
                    'PER_GROUP','Прайс музея',CURRENT_DATE,NOW(),NOW()) RETURNING id
                    """,Long.class,day,"Музей "+i,i+1,"dgis-"+i,LocalTime.of(10+i*2,0),LocalTime.of(11+i*2,0),i==0?100:2000);
        }
        return result;
    }
    private int optimizationPoints(long trip) {
        return jdbc.queryForObject("SELECT count(*)::int FROM route_points p JOIN day_plans d ON d.id=p.day_plan_id WHERE d.trip_id=?",Integer.class,trip);
    }
    @Test
    void budgetOptimizationPreviewDoesNotMutateAndConfirmationIsIdempotent() {
        long owner=user(),trip=trip(owner);long[] ids=optimizationRoute(trip);
        long version=routeVersion(trip);
        var service=optimization();var preview=service.preview(owner,trip,version,3);
        assertEquals("READY",preview.state());
        assertEquals(List.of(ids[1]),preview.plan().removals().stream().map(r->r.pointId()).toList());
        assertEquals(0,new java.math.BigDecimal("2000").compareTo(preview.plan().knownSavings()));
        assertEquals(version,routeVersion(trip));assertEquals(2,optimizationPoints(trip));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM budget_snapshots WHERE trip_id=?",Integer.class,trip));
        assertEquals(preview.previewId(),service.preview(owner,trip,version,3).previewId());
        var applied=service.confirm(owner,trip,preview.previewId(),version,preview.budgetRevision());
        assertEquals("APPLIED",applied.state());assertTrue(applied.appliedRouteVersion()>version);
        assertEquals(1,optimizationPoints(trip));
        assertEquals(ids[0],jdbc.queryForObject("SELECT p.id FROM route_points p JOIN day_plans d ON d.id=p.day_plan_id WHERE d.trip_id=?",Long.class,trip));
        assertEquals(applied.appliedRouteVersion(),service.confirm(owner,trip,preview.previewId(),version,preview.budgetRevision()).appliedRouteVersion());
        assertEquals(1,optimizationPoints(trip));
        assertEquals(0,new java.math.BigDecimal("100").compareTo(tripBudget().get(owner,trip).forecast()));
    }

    @Test
    void budgetOptimizationRejectsStaleRevisionAndRouteAndExpiredPreview() {
        long owner=user(),trip=trip(owner);optimizationRoute(trip);
        var service=optimization();long version=routeVersion(trip);
        var first=service.preview(owner,trip,version,3);
        jdbc.update("INSERT INTO budget_category_limits(trip_id,category,amount) VALUES(?,'FOOD',200)",trip);
        assertThrows(RouteChangedException.class,()->service.confirm(owner,trip,first.previewId(),version,first.budgetRevision()));
        var second=service.preview(owner,trip,version,3);
        jdbc.update("UPDATE trips SET version=version+1 WHERE id=?",trip);
        assertThrows(RouteChangedException.class,()->service.confirm(owner,trip,second.previewId(),version,second.budgetRevision()));
        var third=service.preview(owner,trip,routeVersion(trip),3);
        jdbc.update("UPDATE budget_optimization_previews SET created_at=NOW()-interval '2 hours',expires_at=NOW()-interval '1 hour' WHERE trip_id=?",trip);
        assertEquals("EXPIRED",service.find(owner,trip).state());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.confirm(owner,trip,third.previewId(),third.baseRouteVersion(),third.budgetRevision()));
        assertEquals(2,optimizationPoints(trip));
    }

    @Test
    void budgetOptimizationOnlyOwnerCanDecideAndRejectNeverDeletes() {
        long owner=user(),trip=trip(owner),member=user(),other=user();optimizationRoute(trip);
        jdbc.update("INSERT INTO trip_members(trip_id,user_id,role,created_at,created_by) VALUES(?,?,'PARTICIPANT',NOW(),?)",trip,member,owner);
        var service=optimization();long version=routeVersion(trip);
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.preview(member,trip,version,3));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.preview(other,trip,version,3));
        var preview=service.preview(owner,trip,version,3);
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.confirm(member,trip,preview.previewId(),version,preview.budgetRevision()));
        assertEquals("REJECTED",service.reject(owner,trip,preview.previewId(),version,preview.budgetRevision()).state());
        assertEquals("REJECTED",service.reject(owner,trip,preview.previewId(),version,preview.budgetRevision()).state());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.confirm(owner,trip,preview.previewId(),version,preview.budgetRevision()));
        assertEquals(2,optimizationPoints(trip));assertEquals(version,routeVersion(trip));
    }

    @Test
    void budgetOptimizationPreservesPaidTailAndCannotConfirmEmptyPreview() {
        long owner=user(),trip=trip(owner);long[] ids=optimizationRoute(trip);
        var request=new ru.shturmanai.service.BudgetService.ExpenseRequest(ru.shturmanai.entity.BudgetCategory.TICKETS,
                new java.math.BigDecimal("100"),null,"Аванс",ids[1],ru.shturmanai.entity.BudgetArticleKind.VISIT,false,null);
        tripBudget().addExpense(owner,trip,request,ru.shturmanai.entity.Expense.ExpenseSource.MANUAL);
        var service=optimization();long version=routeVersion(trip);
        var preview=service.preview(owner,trip,version,3);
        assertTrue(preview.plan().removals().isEmpty());
        assertThrows(BadRequestException.class,()->service.confirm(owner,trip,preview.previewId(),version,preview.budgetRevision()));
        assertEquals(2,optimizationPoints(trip));assertEquals(1,expenseCount(trip));
    }

    @Test
    void concurrentBudgetOptimizationConfirmationsApplyOnlyOnce() throws Exception {
        long owner=user(),trip=trip(owner);optimizationRoute(trip);
        var service=optimization();long version=routeVersion(trip);
        var preview=service.preview(owner,trip,version,3);
        var executor=Executors.newFixedThreadPool(2);
        var start=new CountDownLatch(1);
        try {
            Callable<ru.shturmanai.dto.response.BudgetOptimizationPreviewResponse> action=()->{
                start.await();
                return service.confirm(owner,trip,preview.previewId(),version,preview.budgetRevision());
            };
            var first=executor.submit(action);var second=executor.submit(action);start.countDown();
            var a=first.get(20,TimeUnit.SECONDS);var b=second.get(20,TimeUnit.SECONDS);
            assertEquals("APPLIED",a.state());assertEquals(a.appliedRouteVersion(),b.appliedRouteVersion());
            assertEquals(1,optimizationPoints(trip));
            assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM audit_events WHERE event_type='BUDGET_OPTIMIZATION_APPLIED' AND entity_id=? AND metadata LIKE ?",Integer.class,String.valueOf(trip),"%"+preview.previewId()+"%"));
        } finally { executor.shutdownNow(); }
    }

    private ru.shturmanai.service.ManualScheduleService manualSchedule() {
        return app.getBean(ru.shturmanai.service.ManualScheduleService.class);
    }

    @Test
    void manualScheduleMovesAtomicallyAndFixedTimeProtectsFullRegeneration() {
        long owner=user(), trip=trip(owner);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("manual-a"),planningPlace("manual-b")));
        long day=dayIds(trip).getFirst(), id=pointsOfDay(day).getFirst(), version=routeVersion(trip);
        var slot=new ru.shturmanai.service.ManualScheduleService.Slot(id,LocalTime.NOON,LocalTime.of(13,0),null);
        var service=manualSchedule();
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.schedule(owner,trip,day,
                new ru.shturmanai.service.ManualScheduleService.Update(version,List.of(slot),false)));
        assertEquals(version,routeVersion(trip));
        var result=service.schedule(owner,trip,day,new ru.shturmanai.service.ManualScheduleService.Update(version,List.of(slot),true));
        assertEquals(routeVersion(trip),result.routeVersion());
        assertEquals(LocalTime.NOON,result.points().getFirst().startTime());
        assertTrue(result.points().getFirst().fixedTime());
        assertFalse(result.points().getFirst().openingHoursChecked());
        assertFalse(result.points().getFirst().pinned());
        assertTrue(result.warnings().contains("OPENING_HOURS_UNVERIFIED: "+id));
        assertThrows(RouteChangedException.class,()->service.schedule(owner,trip,day,
                new ru.shturmanai.service.ManualScheduleService.Update(version,List.of(slot),true)));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->itinerary.startGeneration(owner,trip,
                new GenerateItineraryRequest(true,routeVersion(trip),null),key()));
        assertEquals(id,pointsOfDay(day).getFirst());
        var released=service.schedule(owner,trip,day,new ru.shturmanai.service.ManualScheduleService.Update(routeVersion(trip),
                List.of(new ru.shturmanai.service.ManualScheduleService.Slot(id,null,null,false)),false));
        assertFalse(released.points().getFirst().fixedTime());
        assertEquals(LocalTime.NOON,released.points().getFirst().startTime());
    }

    @Test
    void changingPreviousVisitCannotMoveBookedTransportAndConflictRollsBackBatch() {
        long owner=user(),trip=trip(owner); var ids=optimizationRoute(trip);
        long day=dayIds(trip).getFirst();
        jdbc.update("UPDATE route_points SET transport_mode='METRO',transport_minutes=20 WHERE id=?",ids[1]);
        var service=manualSchedule();
        var changed=new ru.shturmanai.service.ManualScheduleService.Slot(ids[0],LocalTime.of(10,30),LocalTime.of(11,45),true);
        long before=routeVersion(trip);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.schedule(owner,trip,day,
                new ru.shturmanai.service.ManualScheduleService.Update(before,List.of(changed),true)));
        assertEquals(before,routeVersion(trip));
        assertEquals(LocalTime.of(11,0),jdbc.queryForObject("SELECT end_time FROM route_points WHERE id=?",java.sql.Time.class,ids[0]).toLocalTime());
        bookings().savePoint(owner,trip,ids[1],ru.shturmanai.entity.BudgetArticleKind.TRANSPORT,
                new ru.shturmanai.service.BookingService.Update(routeVersion(trip),booking(true),false));
        long booked=routeVersion(trip);
        var otherwiseValid=new ru.shturmanai.service.ManualScheduleService.Slot(ids[0],LocalTime.of(10,0),LocalTime.of(10,45),true);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.schedule(owner,trip,day,
                new ru.shturmanai.service.ManualScheduleService.Update(booked,List.of(otherwiseValid),true)));
        assertEquals(booked,routeVersion(trip));
        assertFalse(jdbc.queryForObject("SELECT fixed_time FROM route_points WHERE id=?",Boolean.class,ids[0]));
    }

    @Test
    void restDaysAreOwnerOnlyAndSurviveGenerationWithoutAddingVisits() {
        long owner=user(),member=user(),trip=trip(owner);
        joinTrip(owner,trip,member);
        var first=jdbc.queryForObject("SELECT start_date FROM trips WHERE id=?",LocalDate.class,trip);
        var service=manualSchedule();
        var update=new ru.shturmanai.service.ManualScheduleService.RestUpdate(routeVersion(trip),List.of(first),false);
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.rest(member,trip,update));
        var saved=service.rest(owner,trip,update);
        assertEquals(List.of(first),saved.dates());
        assertTrue(dayIds(trip).isEmpty());
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("rest-museum")));
        var plan=app.getBean(ru.shturmanai.service.DayService.class).list(member,trip);
        assertTrue(plan.getFirst().restDay());
        assertEquals("День отдыха",plan.getFirst().title());
        assertTrue(plan.getFirst().points().isEmpty());
        assertFalse(plan.getLast().restDay());
        assertEquals(1,plan.getLast().points().size());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->itinerary.startPartialRebuild(owner,trip,
                new ru.shturmanai.dto.request.PartialRebuildRequest(routeVersion(trip),List.of(plan.getFirst().id())),key()));
    }

    @Test
    void convertingExistingDayRequiresConsentAndProtectsFixedVisit() {
        long owner=user(),trip=trip(owner);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("rest-a"),planningPlace("rest-b")));
        var day=dayIds(trip).getFirst();var id=pointsOfDay(day).getFirst();
        var first=jdbc.queryForObject("SELECT date FROM day_plans WHERE id=?",LocalDate.class,day);
        var service=manualSchedule();
        long ver=routeVersion(trip);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.rest(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.RestUpdate(ver,List.of(first),false)));
        service.schedule(owner,trip,day,new ru.shturmanai.service.ManualScheduleService.Update(ver,
                List.of(new ru.shturmanai.service.ManualScheduleService.Slot(id,null,null,true)),false));
        long fixed=routeVersion(trip);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.rest(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.RestUpdate(fixed,List.of(first),true)));
        assertEquals(fixed,routeVersion(trip));
        assertEquals(List.of(id),pointsOfDay(day));
        service.schedule(owner,trip,day,new ru.shturmanai.service.ManualScheduleService.Update(fixed,
                List.of(new ru.shturmanai.service.ManualScheduleService.Slot(id,null,null,false)),false));
        service.rest(owner,trip,new ru.shturmanai.service.ManualScheduleService.RestUpdate(routeVersion(trip),List.of(first),true));
        assertTrue(pointsOfDay(day).isEmpty());assertEquals(day,dayIds(trip).getFirst());
        service.rest(owner,trip,new ru.shturmanai.service.ManualScheduleService.RestUpdate(routeVersion(trip),List.of(),false));
        assertFalse(app.getBean(ru.shturmanai.service.DayService.class).get(owner,trip,day).restDay());
        assertTrue(pointsOfDay(day).isEmpty());
    }

    private ru.shturmanai.ai.ManualRouteOrder.Slot orderSlot(long point,String start,String end) {
        return new ru.shturmanai.ai.ManualRouteOrder.Slot(point,LocalTime.parse(start),LocalTime.parse(end));
    }
    private ru.shturmanai.ai.ManualRouteOrder.Slot sameSlot(long point) {
        return new ru.shturmanai.ai.ManualRouteOrder.Slot(point,null,null);
    }
    private ru.shturmanai.ai.ManualRouteOrder.DayOrder orderDay(long day,ru.shturmanai.ai.ManualRouteOrder.Slot... points) {
        return new ru.shturmanai.ai.ManualRouteOrder.DayOrder(day,List.of(points));
    }

    @Test
    void reorderPersistsCrossDayMoveWithStableIdentityPriceAndIndependentFlags() {
        long owner=user(),trip=trip(owner);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("order-a"),planningPlace("order-b"),planningPlace("order-c")));
        var ids=dayIds(trip);long first=ids.getFirst(),second=ids.getLast();
        var original=pointsOfDay(first);
        assertEquals(2,original.size());
        long a=original.getFirst(),b=original.getLast(),c=pointsOfDay(second).getFirst();
        String dgis=jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?",String.class,b);
        jdbc.update("""
                UPDATE route_points SET cost_estimate=420, cost_source='MANUAL', visit_price_quality='CONFIRMED',
                  visit_price_unit='PER_GROUP', visit_price_reference='Прайс', visit_price_checked_on=CURRENT_DATE,
                  pinned=true, required_place=true, opening_hours_checked=true WHERE id=?
                """,b);
        long version=routeVersion(trip);
        var desired=List.of(orderDay(first,orderSlot(a,"10:00","11:00")),
                orderDay(second,orderSlot(b,"10:00","11:00"),orderSlot(c,"12:00","13:00")));
        var service=manualSchedule();
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,desired,false)));
        assertEquals(version,routeVersion(trip));assertEquals(original,pointsOfDay(first));
        var result=service.reorder(owner,trip,new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,desired,true));
        assertEquals(routeVersion(trip),result.routeVersion());assertTrue(result.routeVersion()>version);
        assertEquals(List.of(a),pointsOfDay(first));assertEquals(List.of(b,c),pointsOfDay(second));
        assertEquals(3,optimizationPoints(trip));
        var moved=app.getBean(ru.shturmanai.repository.RoutePointRepository.class).findById(b).orElseThrow();
        assertEquals(second,moved.getDayPlanId());assertEquals(dgis,moved.getDgisId());
        assertEquals(0,new java.math.BigDecimal("420").compareTo(moved.getCostEstimate()));
        assertEquals(ru.shturmanai.entity.PriceTerms.Quality.CONFIRMED,moved.getVisitPrice().getQuality());
        assertTrue(moved.isPinned());assertTrue(moved.isRequiredPlace());assertTrue(moved.isFixedTime());
        assertFalse(moved.isOpeningHoursChecked());assertNull(moved.openingWindows());
        assertNull(moved.getTransportMode());assertNull(moved.getTransportCost());
        var next=app.getBean(ru.shturmanai.repository.RoutePointRepository.class).findById(c).orElseThrow();
        assertNotNull(next.getTransportMode());assertNull(next.getTransportCost());
        assertTrue(result.warnings().contains("OPENING_HOURS_UNVERIFIED: "+b));
        assertThrows(RouteChangedException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,desired,true)));
        long current=routeVersion(trip);
        var noOp=service.reorder(owner,trip,new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(current,
                List.of(orderDay(first,sameSlot(a)),orderDay(second,sameSlot(b),sameSlot(c))),false));
        assertEquals(current,noOp.routeVersion());assertEquals(current,routeVersion(trip));
    }

    @Test
    void reorderRejectsInvalidBatchAndSwapsOrderWithoutDeletingPoints() {
        long owner=user(),trip=trip(owner);var ids=optimizationRoute(trip);
        long day=dayIds(trip).getFirst();
        jdbc.update("UPDATE route_points SET transport_mode='METRO',transport_minutes=20 WHERE id=?",ids[1]);
        var service=manualSchedule();long version=routeVersion(trip);
        var beforeA=pointSnapshot(ids[0]);var beforeB=pointSnapshot(ids[1]);
        var overlap=List.of(orderDay(day,orderSlot(ids[1],"10:00","11:30"),orderSlot(ids[0],"11:00","12:00")));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,overlap,true)));
        assertThrows(BadRequestException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,List.of(orderDay(day,sameSlot(ids[1]))),true)));
        assertEquals(beforeA,pointSnapshot(ids[0]));assertEquals(beforeB,pointSnapshot(ids[1]));assertEquals(version,routeVersion(trip));
        var swap=List.of(orderDay(day,orderSlot(ids[1],"10:00","11:00"),orderSlot(ids[0],"12:00","13:00")));
        service.reorder(owner,trip,new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,swap,true));
        assertEquals(List.of(ids[1],ids[0]),pointsOfDay(day));
        assertEquals(2,optimizationPoints(trip));
        assertEquals(0,new java.math.BigDecimal("2000").compareTo(jdbc.queryForObject(
                "SELECT cost_estimate FROM route_points WHERE id=?",java.math.BigDecimal.class,ids[1])));
        assertNull(jdbc.queryForObject("SELECT transport_mode FROM route_points WHERE id=?",String.class,ids[1]));
        assertTrue(jdbc.queryForObject("SELECT fixed_time FROM route_points WHERE id=?",Boolean.class,ids[0]));
    }

    @Test
    void reorderCannotMoveBookedTransportOrDetachLinkedExpense() {
        long owner=user(),trip=trip(owner);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("book-a"),planningPlace("book-b"),planningPlace("book-c")));
        var ids=dayIds(trip);long first=ids.getFirst(),second=ids.getLast();
        long a=pointsOfDay(first).getFirst(),b=pointsOfDay(first).getLast(),c=pointsOfDay(second).getFirst();
        jdbc.update("UPDATE route_points SET transport_mode='METRO',transport_minutes=1 WHERE id=?",b);
        var kind=ru.shturmanai.entity.BudgetArticleKind.TRANSPORT;
        bookings().savePoint(owner,trip,b,kind,new ru.shturmanai.service.BookingService.Update(routeVersion(trip),booking(true),false));
        var desired=List.of(orderDay(first,sameSlot(a)),orderDay(second,orderSlot(b,"10:00","11:00"),orderSlot(c,"12:00","13:00")));
        var service=manualSchedule();long version=routeVersion(trip);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,desired,true)));
        assertEquals(version,routeVersion(trip));
        bookings().savePoint(owner,trip,b,kind,new ru.shturmanai.service.BookingService.Update(routeVersion(trip),null,true));
        jdbc.update("""
                INSERT INTO expenses(trip_id,day_plan_id,category,amount,created_by,route_point_id,article_kind,
                    created_at,updated_at) VALUES (?,?,'TICKETS',400,?,?,'VISIT',NOW(),NOW())
                """,trip,first,owner,b);
        long linked=routeVersion(trip);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(linked,desired,true)));
        assertEquals(linked,routeVersion(trip));assertEquals(List.of(a,b),pointsOfDay(first));
        assertEquals(first,jdbc.queryForObject("SELECT day_plan_id FROM expenses WHERE route_point_id=?",Long.class,b));
    }

    @Test
    void reorderRejectsParticipantForeignDayRestDayAndActiveJob() {
        long owner=user(),member=user(),other=user(),trip=trip(owner),foreign=trip(other);
        joinTrip(owner,trip,member);
        var rest=jdbc.queryForObject("SELECT end_date FROM trips WHERE id=?",LocalDate.class,trip);
        manualSchedule().rest(owner,trip,new ru.shturmanai.service.ManualScheduleService.RestUpdate(routeVersion(trip),List.of(rest),false));
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("owner-museum")));
        long foreignPoint=optimizationRoute(foreign)[0];
        long foreignDay=jdbc.queryForObject("SELECT day_plan_id FROM route_points WHERE id=?",Long.class,foreignPoint);
        var ids=dayIds(trip);long first=ids.getFirst(),last=ids.getLast(),point=pointsOfDay(first).getFirst();
        var service=manualSchedule();long version=routeVersion(trip);
        var update=new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,List.of(orderDay(first,sameSlot(point))),false);
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->service.reorder(member,trip,update));
        long wrongDay=foreignDay;
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,List.of(orderDay(wrongDay)),false)));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.reorder(owner,trip,
                new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(version,List.of(orderDay(first),orderDay(last,sameSlot(point))),true)));
        itinerary.startGeneration(owner,trip,new GenerateItineraryRequest(true,routeVersion(trip),null),key());
        var active=new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(routeVersion(trip),List.of(orderDay(first,sameSlot(point))),false);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->service.reorder(owner,trip,active));
    }

    @Test
    void reorderRecalculatesBothDailyAgendasAndNotifiesParticipantOnce() {
        long owner=user(),member=user(),trip=trip(owner);
        var settings=new ru.shturmanai.ai.DailyPlanningSettings(List.of(),List.of(new ru.shturmanai.ai.DailyPlanningSettings.Meal(
                ru.shturmanai.ai.DailyPlanningSettings.MealKind.LUNCH,ru.shturmanai.ai.DailyPlanningSettings.MealMode.BREAK,
                LocalTime.NOON,LocalTime.of(13,0),60,null,null)));
        var daily=app.getBean(ru.shturmanai.service.DailyPlanningService.class);
        daily.save(owner,trip,new ru.shturmanai.service.DailyPlanningService.Update(routeVersion(trip),settings));
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("meal-a"),planningPlace("meal-b")));
        joinTrip(owner,trip,member);
        var ids=dayIds(trip);long first=ids.getFirst(),second=ids.getLast();
        long a=pointsOfDay(first).getFirst(),b=pointsOfDay(second).getFirst();
        var service=manualSchedule();
        service.reorder(owner,trip,new ru.shturmanai.service.ManualScheduleService.ReorderUpdate(routeVersion(trip),
                List.of(orderDay(first),orderDay(second,orderSlot(a,"10:00","11:00"),orderSlot(b,"14:00","15:00"))),true));
        assertTrue(pointsOfDay(first).isEmpty());assertEquals(List.of(a,b),pointsOfDay(second));
        var agendas=daily.get(owner,trip).days();
        assertEquals(2,agendas.size());
        assertEquals(1,agendas.getFirst().schedule().mealCount());assertEquals(1,agendas.getLast().schedule().mealCount());
        assertEquals(LocalTime.NOON,agendas.getFirst().schedule().blocks().getFirst().start());
        assertEquals("Свободный день",app.getBean(ru.shturmanai.service.DayService.class).get(owner,trip,first).title());
        var notifications=app.getBean(ru.shturmanai.service.TripNotificationService.class).inbox(member,true,10);
        assertEquals(1,notifications.size());
    }

    private ru.shturmanai.service.CatalogPointWriter insertionWriter() {
        return app.getBean(ru.shturmanai.service.CatalogPointWriter.class);
    }
    private ru.shturmanai.dto.request.AddPlaceRequest insertionRequest(long version,String id,String start,String end) {
        return new ru.shturmanai.dto.request.AddPlaceRequest(id,version,LocalTime.parse(start),LocalTime.parse(end),true,false);
    }

    @Test
    void insertCatalogVisitInPlannedDayPreservesIdsPricesAndMeal() {
        long owner=user(),member=user(),trip=trip(owner);var ids=optimizationRoute(trip);
        long day=dayIds(trip).getFirst();
        jdbc.update("UPDATE route_points SET transport_mode='METRO',transport_minutes=15 WHERE id=?",ids[1]);
        var logistics=app.getBean(ru.shturmanai.service.TripLogisticsService.class);
        logistics.save(owner,trip,new ru.shturmanai.service.TripLogisticsService.Update(routeVersion(trip),
                LocalTime.of(9,0),null,ru.shturmanai.ai.TripLogistics.EMPTY));
        var daily=app.getBean(ru.shturmanai.service.DailyPlanningService.class);
        var meal=new ru.shturmanai.ai.DailyPlanningSettings.Meal(ru.shturmanai.ai.DailyPlanningSettings.MealKind.LUNCH,
                ru.shturmanai.ai.DailyPlanningSettings.MealMode.BREAK,LocalTime.of(13,15),LocalTime.of(14,15),60,null,null);
        daily.save(owner,trip,new ru.shturmanai.service.DailyPlanningService.Update(routeVersion(trip),
                new ru.shturmanai.ai.DailyPlanningSettings(List.of(),List.of(meal))));
        joinTrip(owner,trip,member);
        long before=routeVersion(trip);
        var input=insertionRequest(before,"insert-museum","11:15","11:45");
        var result=insertionWriter().addToDay(owner,trip,day,input,planningPlace("insert-museum"));
        long added=result.point().id();
        assertEquals(List.of(ids[0],added,ids[1]),pointsOfDay(day));
        assertEquals(routeVersion(trip),result.routeVersion());assertTrue(result.routeVersion()>before);
        assertEquals("insert-museum",result.point().dgisId());assertTrue(result.point().fixedTime());
        assertNull(result.point().costEstimate());assertFalse(result.point().openingHoursChecked());
        assertEquals(LocalTime.of(11,15),result.point().startTime());
        assertEquals("WALK",result.points().getLast().transportFromPrevious().mode());
        assertNull(result.points().getLast().transportFromPrevious().cost());
        assertEquals(0,new java.math.BigDecimal("2000").compareTo(result.points().getLast().costEstimate()));
        assertEquals(LocalTime.NOON,result.points().getLast().startTime());
        assertEquals(LocalTime.of(13,15),daily.get(owner,trip).days().getFirst().schedule().blocks().getFirst().start());
        assertEquals(1,app.getBean(ru.shturmanai.service.TripNotificationService.class).inbox(member,true,10).size());
        assertThrows(RouteChangedException.class,()->insertionWriter().addToDay(owner,trip,day,input,planningPlace("insert-museum")));
        assertEquals(3,optimizationPoints(trip));
    }

    @Test
    void insertCatalogVisitCannotDetachPaidRoadAndRollsBackOnOverlap() {
        long owner=user(),trip=trip(owner);var ids=optimizationRoute(trip);
        long day=dayIds(trip).getFirst();
        jdbc.update("UPDATE route_points SET transport_mode='METRO',transport_minutes=15 WHERE id=?",ids[1]);
        long before=routeVersion(trip);
        var a=pointSnapshot(ids[0]);var b=pointSnapshot(ids[1]);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->insertionWriter().addToDay(owner,trip,day,
                insertionRequest(before,"new-museum","10:30","11:30"),planningPlace("new-museum")));
        assertEquals(a,pointSnapshot(ids[0]));assertEquals(b,pointSnapshot(ids[1]));
        jdbc.update("""
                INSERT INTO expenses(trip_id,day_plan_id,category,amount,created_by,route_point_id,article_kind,
                    created_at,updated_at) VALUES (?,?,'TRANSPORT',120,?,?,'TRANSPORT',NOW(),NOW())
                """,trip,day,owner,ids[1]);
        long version=routeVersion(trip);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->insertionWriter().addToDay(owner,trip,day,
                insertionRequest(version,"new-museum","11:15","11:45"),planningPlace("new-museum")));
        assertEquals(version,routeVersion(trip));assertEquals(List.of(ids[0],ids[1]),pointsOfDay(day));
        assertEquals(day,jdbc.queryForObject("SELECT day_plan_id FROM expenses WHERE route_point_id=?",Long.class,ids[1]));
        assertEquals(a,pointSnapshot(ids[0]));assertEquals(b,pointSnapshot(ids[1]));
    }

    @Test
    void insertionRejectsUnverifiedPlaceAndForeignParticipantAndDuplicate() {
        long owner=user(),member=user(),other=user(),trip=trip(owner),foreign=trip(other);
        var ids=optimizationRoute(trip);optimizationRoute(foreign);joinTrip(owner,trip,member);
        long day=dayIds(trip).getFirst(),foreignDay=dayIds(foreign).getFirst(),before=routeVersion(trip);
        var input=insertionRequest(before,"new-museum","14:00","15:00");
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->insertionWriter().addToDay(member,trip,day,input,planningPlace("new-museum")));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->insertionWriter().addToDay(owner,trip,foreignDay,input,planningPlace("new-museum")));
        assertThrows(BadRequestException.class,()->insertionWriter().addToDay(owner,trip,day,input,null));
        assertThrows(BadRequestException.class,()->insertionWriter().addToDay(owner,trip,day,input,planningPlace("wrong-id")));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->insertionWriter().addToDay(owner,trip,day,
                insertionRequest(before,"dgis-0","14:00","15:00"),planningPlace("dgis-0")));
        assertEquals(before,routeVersion(trip));assertEquals(List.of(ids[0],ids[1]),pointsOfDay(day));
    }

    private ru.shturmanai.service.BookingService bookings() {
        return app.getBean(ru.shturmanai.service.BookingService.class);
    }

    private ru.shturmanai.entity.BookingDetails booking(boolean paid) {
        return new ru.shturmanai.entity.BookingDetails(ru.shturmanai.entity.BookingDetails.Kind.TICKET,
                paid?ru.shturmanai.entity.BookingDetails.Status.PURCHASED:ru.shturmanai.entity.BookingDetails.Status.RESERVED,
                1,"Музей","PRIVATE-BOOKING-REFERENCE","PRIVATE-BOOKING-NOTE");
    }

    @Test
    void bookingHttpProtectsDetailsAndRequiresVersionAndConfirmedRelease() throws Exception {
        long owner=account(), member=account(), stranger=account(), trip=trip(owner);
        joinTrip(owner,trip,member);
        long id=optimizationRoute(trip)[1], version=routeVersion(trip);
        var auth=app.getBean(AuthService.class);
        var ownerJwt=auth.login(new LoginRequest(email(owner),"OldPass123")).accessToken();
        var memberJwt=auth.login(new LoginRequest(email(member),"OldPass123")).accessToken();
        var strangerJwt=auth.login(new LoginRequest(email(stranger),"OldPass123")).accessToken();
        String root="/api/v1/trips/"+trip+"/bookings", path=root+"/points/"+id+"/VISIT";
        var mapper=app.getBean(tools.jackson.databind.json.JsonMapper.class);
        String body=mapper.writeValueAsString(new ru.shturmanai.service.BookingService.Update(version,booking(false),false));
        try(var client=HttpClient.newHttpClient()) {
            assertEquals(403,http(client,"PUT",path,body,null,null,memberJwt).statusCode());
            assertEquals(404,http(client,"PUT",path,body,null,null,strangerJwt).statusCode());
            var created=http(client,"PUT",path,body,null,null,ownerJwt);
            assertEquals(200,created.statusCode(),created.body());
            assertTrue(created.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
            assertTrue(created.body().contains("PRIVATE-BOOKING-REFERENCE"));
            assertTrue(routeVersion(trip)>version);
            assertEquals(409,http(client,"PUT",path,body,null,null,ownerJwt).statusCode());
            assertEquals(403,http(client,"GET",root,null,null,null,memberJwt).statusCode());
            assertEquals(404,http(client,"GET",root,null,null,null,strangerJwt).statusCode());
            var visible=http(client,"GET","/api/v1/trips/"+trip+"/days",null,null,null,memberJwt);
            assertEquals(200,visible.statusCode());
            assertFalse(visible.body().contains("PRIVATE-BOOKING"));
            assertTrue(json(visible.body()).get(0).path("points").get(1).path("visitBooked").asBoolean());
            assertEquals(1,bookings().get(owner,trip).points().size());
            String release=mapper.writeValueAsString(new ru.shturmanai.service.BookingService.Update(routeVersion(trip),null,false));
            assertEquals(409,http(client,"PUT",path,release,null,null,ownerJwt).statusCode());
            String confirmed=mapper.writeValueAsString(new ru.shturmanai.service.BookingService.Update(routeVersion(trip),null,true));
            assertEquals(200,http(client,"PUT",path,confirmed,null,null,ownerJwt).statusCode());
            assertTrue(bookings().get(owner,trip).points().isEmpty());
            assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM audit_events WHERE metadata LIKE '%PRIVATE-BOOKING%'",Integer.class));
        }
    }

    @Test
    void unpinnedReservationInvalidatesBudgetPreviewAndBlocksFullRegeneration() {
        long owner=user(), trip=trip(owner); var ids=optimizationRoute(trip);
        long version=routeVersion(trip);
        var preview=optimization().preview(owner,trip,version,3);
        assertEquals(List.of(ids[1]),preview.plan().removals().stream().map(r->r.pointId()).toList());
        var visit=ru.shturmanai.entity.BudgetArticleKind.VISIT;
        var saved=bookings().savePoint(owner,trip,ids[1],visit,new ru.shturmanai.service.BookingService.Update(version,booking(false),false));
        assertEquals(routeVersion(trip),saved.routeVersion());
        assertFalse(jdbc.queryForObject("SELECT pinned FROM route_points WHERE id=?",Boolean.class,ids[1]));
        assertThrows(RouteChangedException.class,()->optimization().confirm(owner,trip,preview.previewId(),version,preview.budgetRevision()));
        var current=optimization().preview(owner,trip,routeVersion(trip),3);
        assertTrue(current.plan().removals().isEmpty());
        assertEquals("BOOKING_PROTECTED",current.plan().blockedTails().getFirst().reason());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->itinerary.startGeneration(owner,trip,
                new GenerateItineraryRequest(true,routeVersion(trip),null),key()));
        assertEquals(2,optimizationPoints(trip));
        bookings().savePoint(owner,trip,ids[1],visit,new ru.shturmanai.service.BookingService.Update(routeVersion(trip),null,true));
        assertEquals(1,optimization().preview(owner,trip,routeVersion(trip),3).plan().removals().size());
    }

    @Test
    void bookedTransportPreventsReplacementOfPreviousPointAndScheduleChanges() {
        long owner=user(), trip=trip(owner); var ids=optimizationRoute(trip);
        jdbc.update("UPDATE route_points SET transport_mode='METRO',transport_minutes=20 WHERE id=?",ids[1]);
        var kind=ru.shturmanai.entity.BudgetArticleKind.TRANSPORT;
        bookings().savePoint(owner,trip,ids[1],kind,new ru.shturmanai.service.BookingService.Update(routeVersion(trip),booking(false),false));
        var window=bookings().get(owner,trip).points().getFirst().window();
        assertEquals(Long.valueOf(ids[0]),window.previousPointId());
        assertEquals(LocalTime.of(11,0),window.start());
        assertEquals(LocalTime.of(12,0),window.end());
        var replace=new ru.shturmanai.dto.request.ReplacePointRequest(routeVersion(trip),"new-museum",false);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->app.getBean(ru.shturmanai.service.CatalogPointService.class).replace(owner,trip,ids[0],replace));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->app.getBean(ru.shturmanai.service.CatalogPointWriter.class).replace(owner,trip,ids[0],replace,planningPlace("new-museum")));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->app.getBean(ru.shturmanai.service.RoutePointService.class).clearTransport(owner,trip,ids[1]));
        var daily=app.getBean(ru.shturmanai.service.DailyPlanningService.class);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->daily.save(owner,trip,
                new ru.shturmanai.service.DailyPlanningService.Update(routeVersion(trip),new ru.shturmanai.ai.DailyPlanningSettings(List.of(),List.of()))));
        var mapper=app.getBean(tools.jackson.databind.json.JsonMapper.class);
        var update=mapper.readValue("{\"peopleCount\":2,\"version\":"+routeVersion(trip)+"}",ru.shturmanai.dto.request.UpdateTripRequest.class);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->app.getBean(ru.shturmanai.service.TripService.class).update(owner,trip,update));
        var chat=app.getBean(ru.shturmanai.service.ChatStore.class);
        var change=new ru.shturmanai.ai.ChatResponse.PointChange(ids[1],null,null,null,null,null,null,null,null,null,true);
        var proposal=chat.saveAiReply(trip,null,new ru.shturmanai.ai.ChatResponse("Убрать дорогу",List.of(change)));
        var result=chat.applyProposal(owner,trip,proposal.getId(),routeVersion(trip));
        assertEquals(1,result.get("rejectedChanges"));
        assertEquals(20,jdbc.queryForObject("SELECT transport_minutes FROM route_points WHERE id=?",Integer.class,ids[1]));
    }

    @Test
    void purchasedBookingUsesExistingExpenseWithoutCreatingDuplicateOrErasingFact() {
        long owner=user(), trip=trip(owner);var ids=optimizationRoute(trip);
        var kind=ru.shturmanai.entity.BudgetArticleKind.VISIT;
        var saved=bookings().savePoint(owner,trip,ids[1],kind,new ru.shturmanai.service.BookingService.Update(routeVersion(trip),booking(true),false));
        assertTrue(saved.points().getFirst().paymentNeedsReview());
        assertEquals(0,expenseCount(trip));
        tripBudget().addExpense(owner,trip,new ru.shturmanai.service.BudgetService.ExpenseRequest(ru.shturmanai.entity.BudgetCategory.TICKETS,
                new java.math.BigDecimal("2000"),null,"Оплачено",ids[1],kind,true,null),ru.shturmanai.entity.Expense.ExpenseSource.MANUAL);
        var view=bookings().get(owner,trip).points().getFirst();
        assertEquals(0,new java.math.BigDecimal("2000").compareTo(view.linkedExpensesRub()));
        assertTrue(view.articleSettled());assertFalse(view.paymentNeedsReview());
        var budget=tripBudget().get(owner,trip);
        assertEquals(0,new java.math.BigDecimal("2100").compareTo(budget.forecast()));
        bookings().savePoint(owner,trip,ids[1],kind,new ru.shturmanai.service.BookingService.Update(routeVersion(trip),null,true));
        assertEquals(1,expenseCount(trip));
        assertTrue(jdbc.queryForObject("SELECT pinned FROM route_points WHERE id=?",Boolean.class,ids[1]));
        assertEquals(0,new java.math.BigDecimal("2000").compareTo(tripBudget().get(owner,trip).breakdown().factTotal()));
    }

    @Test
    void logisticsBookingsSurviveGenerationAndDoNotEnterJobPayload() {
        long owner=user(), trip=trip(owner);
        var first=LocalDate.of(2027,5,10);
        var pos=new ru.shturmanai.ai.TripLogistics.Position(new java.math.BigDecimal("55.79"),new java.math.BigDecimal("49.10"),"PRIVATE-POSITION");
        var config=new ru.shturmanai.ai.TripLogistics(new ru.shturmanai.ai.TripLogistics.Endpoint(pos,30),null,
                List.of(new ru.shturmanai.ai.TripLogistics.Stay(first,first.plusDays(1),pos,true,true)));
        var logistics=app.getBean(ru.shturmanai.service.TripLogisticsService.class);
        logistics.save(owner,trip,new ru.shturmanai.service.TripLogisticsService.Update(routeVersion(trip),LocalTime.of(10,0),null,config));
        var arrival=new ru.shturmanai.entity.LogisticsBookings.Target(ru.shturmanai.entity.LogisticsBookings.Scope.ARRIVAL,null);
        var stay=new ru.shturmanai.entity.LogisticsBookings.Target(ru.shturmanai.entity.LogisticsBookings.Scope.STAY,first);
        bookings().saveLogistics(owner,trip,new ru.shturmanai.service.BookingService.LogisticsUpdate(routeVersion(trip),arrival,booking(true),false));
        bookings().saveLogistics(owner,trip,new ru.shturmanai.service.BookingService.LogisticsUpdate(routeVersion(trip),stay,booking(false),false));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->logistics.save(owner,trip,
                new ru.shturmanai.service.TripLogisticsService.Update(routeVersion(trip),LocalTime.of(11,0),null,config)));
        var altered=new GenerateItineraryRequest(false,null,null,new GenerateItineraryRequest.PlanningRequest(LocalTime.of(11,0),null,List.of(),false));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->itinerary.startGeneration(owner,trip,altered,key()));
        var job=enqueue(owner,trip,key());
        assertFalse(jobs.getOwned(owner,job.jobId()).getRequestPayload().contains("PRIVATE-BOOKING"));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->bookings().saveLogistics(owner,trip,
                new ru.shturmanai.service.BookingService.LogisticsUpdate(routeVersion(trip),stay,null,true)));
        applyCatalogJob(owner,job,List.of(planningPlace("booking-museum")));
        assertEquals(2,bookings().get(owner,trip).logistics().size());
        assertEquals(LocalTime.of(10,0),logistics.get(owner,trip).arrivalTime());
        assertEquals(0,expenseCount(trip));
    }

    @Test
    void adverseWeatherWarnsButDoesNotSearchReplacementForTicketedPark() {
        long owner=user(), trip=trip(owner);
        LocalDate date=weatherTrip(owner,trip);
        long park=pointId(trip,"a-park");
        bookings().savePoint(owner,trip,park,ru.shturmanai.entity.BudgetArticleKind.VISIT,
                new ru.shturmanai.service.BookingService.Update(routeVersion(trip),booking(true),false));
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("Europe/Moscow")))
                .thenReturn(rainyForecast(date));
        var service=weatherRebuild(weather,catalog);
        var preview=service.preview(owner,trip,new ru.shturmanai.dto.request.WeatherRebuildRequest(routeVersion(trip)),key());
        assertTrue(preview.forecastAvailable());
        assertTrue(preview.risks().stream().anyMatch(r->r.pointId()==park && r.protectedPoint()));
        assertTrue(preview.alternatives().isEmpty());
        org.mockito.Mockito.verifyNoInteractions(catalog);
        assertEquals("a-park",jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?",String.class,park));
    }

    private ru.shturmanai.service.ChatExpenseProposalService chatExpense() {
        return app.getBean(ru.shturmanai.service.ChatExpenseProposalService.class);
    }
    private ru.shturmanai.entity.ChatMessage expenseReply(long sender,long trip,Long day,String text,String amount,String category) {
        var chat=app.getBean(ru.shturmanai.service.ChatStore.class);
        var source=chat.saveUserMessage(sender,trip,day,text);
        return chat.saveAiReply(trip,day,source.getId(),new ru.shturmanai.ai.ChatResponse("Модель не записывает расход",List.of(),
                new ru.shturmanai.ai.ChatResponse.ExpenseSuggestion(new java.math.BigDecimal(amount),category)));
    }
    private int expenseCount(long trip) {
        return jdbc.queryForObject("SELECT count(*)::int FROM expenses WHERE trip_id=?",Integer.class,trip);
    }

    @Test
    void chatExpenseRequiresConfirmationAndReplaysEvenAfterDeletingExpense() {
        long owner=user(), trip=trip(owner);
        budgetPoint(trip);
        long day=dayIds(trip).getFirst();
        var reply=expenseReply(owner,trip,day,"Потратил 650,25 ₽ на обед","650.25","FOOD");
        var p=chatExpense().get(owner,trip,reply.getId());
        assertEquals("PENDING",p.status());assertEquals(day,p.dayPlanId());
        assertEquals(LocalDate.of(2027,5,10),p.dayDate());
        assertEquals(new java.math.BigDecimal("650.25"),p.amount());
        assertEquals(0,expenseCount(trip));assertEquals(0,tripBudget().get(owner,trip).factTotal().signum());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->chatExpense().confirm(owner,trip,reply.getId(),p.id()+1));
        var applied=chatExpense().confirm(owner,trip,reply.getId(),p.id());
        assertEquals("APPLIED",applied.status());
        var history=app.getBean(ru.shturmanai.service.ChatService.class).toResponse(reply);
        var visible=(ru.shturmanai.dto.response.ChatExpenseProposalResponse)history.metadata().get("expenseProposal");
        assertEquals("APPLIED",visible.status());
        assertEquals(applied.appliedExpenseId(),visible.appliedExpenseId());
        assertEquals("CHAT",jdbc.queryForObject("SELECT source FROM expenses WHERE id=?",String.class,applied.appliedExpenseId()));
        assertEquals(p.id(),jdbc.queryForObject("SELECT chat_expense_proposal_id FROM expenses WHERE id=?",Long.class,applied.appliedExpenseId()));
        assertEquals(1,expenseCount(trip));assertEquals(new java.math.BigDecimal("650.25"),tripBudget().get(owner,trip).factTotal());
        assertEquals(applied.appliedExpenseId(),chatExpense().confirm(owner,trip,reply.getId(),p.id()).appliedExpenseId());
        assertEquals(1,expenseCount(trip));
        tripBudget().deleteExpense(owner,trip,applied.appliedExpenseId());
        assertEquals(applied.appliedExpenseId(),chatExpense().confirm(owner,trip,reply.getId(),p.id()).appliedExpenseId());
        assertEquals(0,expenseCount(trip));
    }

    @Test
    void participantMayProposeButOnlyOwnerCanDecideAndRejectIsFinal() {
        long owner=user(),trip=trip(owner),member=user(),other=user();
        jdbc.update("INSERT INTO trip_members(trip_id,user_id,role,created_at,created_by) VALUES(?,?,'PARTICIPANT',NOW(),?)",trip,member,owner);
        var reply=expenseReply(member,trip,null,"Заплатила 250 ₽ за метро","250","TRANSPORT");
        var p=chatExpense().get(member,trip,reply.getId());
        assertNull(p.dayPlanId());
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->chatExpense().confirm(member,trip,reply.getId(),p.id()));
        assertThrows(ru.shturmanai.exception.ForbiddenException.class,()->chatExpense().reject(member,trip,reply.getId(),p.id()));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->chatExpense().get(other,trip,reply.getId()));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->chatExpense().confirm(other,trip,reply.getId(),p.id()));
        assertEquals("REJECTED",chatExpense().reject(owner,trip,reply.getId(),p.id()).status());
        assertEquals("REJECTED",chatExpense().reject(owner,trip,reply.getId(),p.id()).status());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->chatExpense().confirm(owner,trip,reply.getId(),p.id()));
        assertEquals(0,expenseCount(trip));
    }

    @Test
    void chatCannotFabricateExpenseFromHistoryOrWrongAmount() {
        long owner=user(),trip=trip(owner);
        var wrong=expenseReply(owner,trip,null,"Потратил 500 ₽ на обед","600","FOOD");
        var history=expenseReply(owner,trip,null,"Подтверждаю предыдущую запись","500","FOOD");
        var fake=expenseReply(owner,trip,null,"Сколько осталось?","500","FOOD");
        var chat=app.getBean(ru.shturmanai.service.ChatStore.class);
        var withoutSource=chat.saveAiReply(trip,null,new ru.shturmanai.ai.ChatResponse("Текст ИИ",List.of(),
                new ru.shturmanai.ai.ChatResponse.ExpenseSuggestion(new java.math.BigDecimal("500"),"FOOD")));
        for(var reply:List.of(wrong,history,fake,withoutSource)) {
            assertThrows(ru.shturmanai.exception.NotFoundException.class,()->chatExpense().get(owner,trip,reply.getId()));
            assertTrue(reply.getContent().contains("Расход не подготовлен"));
        }
        assertEquals(0,expenseCount(trip));
    }

    @Test
    void expiredExpenseAndChangedDayCannotBeConfirmed() {
        long owner=user(),trip=trip(owner);budgetPoint(trip);
        long day=dayIds(trip).getFirst();
        var first=expenseReply(owner,trip,day,"Потратил 500 ₽ на обед","500","FOOD");
        var expiry=chatExpense().get(owner,trip,first.getId());
        jdbc.update("""
                UPDATE chat_expense_proposals SET created_at=(clock_timestamp() AT TIME ZONE 'UTC')-interval '2 days',
                    expires_at=(clock_timestamp() AT TIME ZONE 'UTC')-interval '1 day' WHERE id=?
                """,expiry.id());
        assertEquals("EXPIRED",chatExpense().get(owner,trip,first.getId()).status());
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->chatExpense().confirm(owner,trip,first.getId(),expiry.id()));
        var second=expenseReply(owner,trip,day,"Потратил 600 ₽ на экскурсию","600","TICKETS");
        var p=chatExpense().get(owner,trip,second.getId());
        jdbc.update("UPDATE day_plans SET date='2027-05-11' WHERE id=?",day);
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->chatExpense().confirm(owner,trip,second.getId(),p.id()));
        assertEquals(0,expenseCount(trip));
    }

    @Test
    void parallelChatExpenseConfirmationsWriteOneExpense() throws Exception {
        long owner=user(),trip=trip(owner);
        var reply=expenseReply(owner,trip,null,"Потратили 499 ₽ на билеты","499","TICKETS");
        var p=chatExpense().get(owner,trip,reply.getId());
        var start=new CountDownLatch(1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Long> confirm=()->{start.await();return chatExpense().confirm(owner,trip,reply.getId(),p.id()).appliedExpenseId();};
            var first=pool.submit(confirm);var second=pool.submit(confirm);start.countDown();
            assertEquals(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,expenseCount(trip));
    }

    @Test
    void expenseProposalIsScopedToTripAndCannotBeAppliedAsRouteProposal() {
        long owner=user(),trip=trip(owner),another=trip(owner);
        var reply=expenseReply(owner,trip,null,"Потратил 200 ₽ на автобус","200","TRANSPORT");
        var p=chatExpense().get(owner,trip,reply.getId());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,
                ()->chatExpense().confirm(owner,another,reply.getId(),p.id()));
        var route=app.getBean(ru.shturmanai.service.ChatStore.class);
        assertThrows(BadRequestException.class,()->route.applyProposal(owner,trip,reply.getId(),routeVersion(trip)));
        assertThrows(BadRequestException.class,()->route.rejectProposal(owner,trip,reply.getId()));
        assertEquals("PENDING",chatExpense().get(owner,trip,reply.getId()).status());
        assertEquals(0,expenseCount(trip));
    }

    private String key() { return UUID.randomUUID().toString(); }
    private int quota(long user) {
        return counter(user, "FULL_GENERATION");
    }
    private int attempts(long user) { return counter(user, "FULL_GENERATION_ATTEMPTS"); }
    private int results(long user) { return counter(user, "FULL_GENERATION_RESULTS"); }
    private int counter(long user, String metric) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(value), 0)::int FROM usage_counters WHERE scope='USER' AND subject_id=? AND metric=?", Integer.class, user, metric);
    }
    private GenerateJobResponse enqueue(long user, long trip, String key) {
        return itinerary.startGeneration(user, trip, null, key);
    }

    @Test
    void concurrentSameKeyReturnsOneJobAndChargesOnce() throws Exception {
        long user = user(), trip = trip(user), other = trip(user);
        String key = key();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var barrier = new CyclicBarrier(2);
            Callable<GenerateJobResponse> request = () -> { barrier.await(10, TimeUnit.SECONDS); return enqueue(user, trip, key); };
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
        assertEquals(1, quota(user));
        assertEquals(1, attempts(user));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM ai_generation_jobs", Long.class));
        assertEquals(202, jdbc.queryForObject("SELECT status_code FROM idempotency_records", Integer.class));
        var conflict = assertThrows(IdempotencyException.class, () -> enqueue(user, other, key));
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.getCode());
        assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(IdempotencyException.class,
                () -> itinerary.startGeneration(user, trip, new GenerateItineraryRequest(true, 1L, null), key)).getCode());
        assertEquals("IDEMPOTENCY_KEY_REQUIRED", assertThrows(IdempotencyException.class,
                () -> enqueue(user, other, null)).getCode());
        assertEquals("IDEMPOTENCY_KEY_INVALID", assertThrows(IdempotencyException.class,
                () -> enqueue(user, other, "not-a-uuid")).getCode());
        assertEquals(1, quota(user));
    }

    @Test
    void runningWorkersDoNotFillWaitingQueueAndClaimsAreUnique() throws Exception {
        long a = user(), b = user();
        enqueue(a, trip(a), key()); enqueue(b, trip(b), key());
        try (var pool = Executors.newFixedThreadPool(3)) {
            var barrier = new CyclicBarrier(3);
            Callable<Optional<AiJobService.ClaimedJob>> claim = () -> { barrier.await(10, TimeUnit.SECONDS); return jobs.claimNext(); };
            var one = pool.submit(claim); var two = pool.submit(claim); var three = pool.submit(claim);
            var claims = List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS), three.get(15, TimeUnit.SECONDS));
            assertEquals(2, claims.stream().flatMap(Optional::stream).map(AiJobService.ClaimedJob::id).distinct().count());
            assertEquals(2, claims.stream().filter(Optional::isPresent).count());
        }
        long c = user(), d = user(), e = user();
        long tc = trip(c), td = trip(d), te = trip(e);
        String ck = key();
        var pending = enqueue(c, tc, ck);
        enqueue(d, td, key());
        var full = assertThrows(QueueFullException.class, () -> enqueue(e, te, key()));
        assertEquals(0, quota(e));
        assertEquals(pending, enqueue(c, tc, ck));
        assertTrue(jobs.claimNext().isEmpty());
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM ai_generation_jobs WHERE status='PENDING'", Long.class));
        var response = new GlobalExceptionHandler().handleQueueFull(full, new MockHttpServletRequest());
        assertEquals(503, response.getStatusCode().value());
        assertEquals("5", response.getHeaders().getFirst("Retry-After"));
        assertEquals("QUEUE_FULL", Objects.requireNonNull(response.getBody()).code());
    }

    @Test
    void simultaneousAdmissionsCannotExceedTheLastWaitingSlot() throws Exception {
        long initial = user();
        enqueue(initial, trip(initial), key());
        long left = user(), right = user(), leftTrip = trip(left), rightTrip = trip(right);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> tryEnqueue(barrier, left, leftTrip));
            var b = pool.submit(() -> tryEnqueue(barrier, right, rightTrip));
            int accepted = (a.get(15, TimeUnit.SECONDS) ? 1 : 0) + (b.get(15, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, accepted);
        }
        assertEquals(1, quota(left) + quota(right));
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM ai_generation_jobs WHERE status='PENDING'", Long.class));
    }

    private boolean tryEnqueue(CyclicBarrier barrier, long owner, long trip) throws Exception {
        barrier.await(10, TimeUnit.SECONDS);
        try { enqueue(owner, trip, key()); return true; }
        catch (QueueFullException full) { return false; }
    }

    @Test
    void latestGenerationJobIsOwnerOnlyAndReadOnlyV51() throws Exception {
        long owner=account(), stranger=account(), trip=trip(owner);
        var auth=app.getBean(AuthService.class);
        String ownerJwt=auth.login(new LoginRequest(email(owner),"OldPass123")).accessToken();
        String strangerJwt=auth.login(new LoginRequest(email(stranger),"OldPass123")).accessToken();
        String path="/api/v1/trips/"+trip+"/itinerary/jobs/latest";
        try(var client=HttpClient.newHttpClient()) {
            assertEquals(401,http(client,"GET",path,null,null,null,null).statusCode());
            assertEquals(404,http(client,"GET",path,null,null,null,strangerJwt).statusCode());
            assertEquals(204,http(client,"GET",path,null,null,null,ownerJwt).statusCode());
            long version=jdbc.queryForObject("SELECT version FROM trips WHERE id=?",Long.class,trip);
            assertThrows(RouteChangedException.class,()->itinerary.startGeneration(owner,trip,new GenerateItineraryRequest(false,version+1,null),key()));
            assertEquals(0,attempts(owner));
            var job=enqueue(owner,trip,key());
            var response=http(client,"GET",path,null,null,null,ownerJwt);
            assertEquals(200,response.statusCode());
            assertEquals(job.jobId(),json(response.body()).get("jobId").asLong());
            assertEquals("PENDING",json(response.body()).get("status").asText());
            assertEquals(1,attempts(owner));
            assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM ai_generation_jobs",Long.class));
            assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM provider_usage",Long.class));
            assertEquals(404,http(client,"GET",path,null,null,null,strangerJwt).statusCode());
        }
    }

    @Test
    void apiAndDatabaseContractSnapshotV49() throws Exception {
        try(var client=HttpClient.newHttpClient()){
            String base="http://127.0.0.1:"+app.getEnvironment().getRequiredProperty("local.server.port");
            var response=client.send(HttpRequest.newBuilder(URI.create(base+"/v3/api-docs")).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,response.statusCode());
            ContractSnapshotV49.exportOrVerify(response.body(),jdbc);
        }
    }

    @Test
    void pendingTimeoutRefundsOnceAndRunningTimeoutCannotBeClaimedAgain() {
        long owner = user(), trip = trip(owner);
        var pending = enqueue(owner, trip, key());
        assertEquals(1, quota(owner));
        LocalDateTime createdUtc = jdbc.queryForObject("SELECT created_at FROM ai_generation_jobs WHERE id=?",
                (rs, row) -> rs.getObject(1, LocalDateTime.class), pending.jobId());
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        assertNotNull(createdUtc);
        assertTrue(!createdUtc.isBefore(nowUtc.minusSeconds(30)) && !createdUtc.isAfter(nowUtc.plusSeconds(30)),
                () -> "created_at должен хранить UTC без смещения JVM: БД=" + createdUtc + ", UTC=" + nowUtc);
        assertEquals(createdUtc, jobs.getOwned(owner, pending.jobId()).getCreatedAt());
        jdbc.update("UPDATE ai_generation_jobs SET created_at = (NOW() AT TIME ZONE 'UTC') - INTERVAL '6 minutes' WHERE id=?", pending.jobId());
        assertTrue(jobs.expiredCandidates().stream().anyMatch(ref -> pending.jobId().equals(ref.getId())),
                "Просроченная PENDING должна попадать в выборку кандидатов");
        assertTrue(jobs.failExpired(pending.jobId(), trip));
        assertFalse(jobs.failExpired(pending.jobId(), trip));
        assertEquals(0, quota(owner));
        assertTrue(jobs.getOwned(owner, pending.jobId()).getErrorMessage().startsWith("QUEUE_TIMEOUT"));
        var running = enqueue(owner, trip, key());
        assertEquals(running.jobId(), jobs.claimNext().orElseThrow().id());
        jdbc.update("UPDATE ai_generation_jobs SET started_at = (NOW() AT TIME ZONE 'UTC') - INTERVAL '11 minutes' WHERE id=?", running.jobId());
        assertThrows(RouteChangedException.class, () -> jobs.requireCurrent(running.jobId()));
        assertTrue(jobs.expiredCandidates().stream().anyMatch(ref -> running.jobId().equals(ref.getId())),
                "Просроченная RUNNING должна попадать в выборку кандидатов");
        assertTrue(jobs.failExpired(running.jobId(), trip));
        assertFalse(jobs.failExpired(running.jobId(), trip));
        assertEquals(0, quota(owner));
        assertEquals(2, attempts(owner));
        assertEquals(0, results(owner));
        assertTrue(jobs.claimNext().isEmpty());
    }

    @Test
    void expiredLeaseBeforeProviderIsRetriedOnceAndOldClaimIsFenced() {
        configureBudget(1000,1000);
        long owner=user(), trip=trip(owner);
        var job=enqueue(owner,trip,key());
        var first=jobs.claimNext().orElseThrow();
        assertEquals(1,first.attempt());
        var start=jobs.getOwned(owner,job.jobId()).getStartedAt();
        jdbc.update("UPDATE ai_generation_jobs SET lease_expires_at=(NOW() AT TIME ZONE 'UTC')-interval '1 second' WHERE id=?",job.jobId());
        assertTrue(jobs.expiredCandidates().stream().anyMatch(x->x.getId().equals(job.jobId())));
        assertTrue(jobs.failExpired(job.jobId(),trip));
        assertEquals(AiJobStatus.PENDING,jobs.getOwned(owner,job.jobId()).getStatus());
        assertEquals(1,quota(owner));
        assertTrue(jobs.claimNext().isEmpty()); // backoff
        jdbc.update("UPDATE ai_generation_jobs SET next_attempt_at=(NOW() AT TIME ZONE 'UTC')-interval '1 second' WHERE id=?",job.jobId());
        var second=jobs.claimNext().orElseThrow();
        assertEquals(job.jobId(),second.id());assertEquals(2,second.attempt());
        assertEquals(start,jobs.getOwned(owner,job.jobId()).getStartedAt());
        new ProviderCallContext(owner,job.jobId(),first.attempt()).run(()->{
            assertThrows(RouteChangedException.class,()->jobs.requireCurrent(job.jobId()));
            jobs.fail(job.jobId(),"STALE_WORKER");
            assertThrows(ProviderBudgetException.class,()->gate().execute(ProviderOperation.DGIS_PLACES,()->fail("Stale provider call")));
            app.getBean(ItineraryApplyService.class).apply(job.jobId(),"{}",SelectionMode.AI,null,prepared(false));
        });
        assertEquals(AiJobStatus.RUNNING,jobs.getOwned(owner,job.jobId()).getStatus());
        assertEquals(0,callCount());
        jdbc.update("UPDATE ai_generation_jobs SET lease_expires_at=(NOW() AT TIME ZONE 'UTC')-interval '1 second' WHERE id=?",job.jobId());
        assertTrue(jobs.failExpired(job.jobId(),trip));
        assertEquals(AiJobStatus.DEAD,jobs.getOwned(owner,job.jobId()).getStatus());
        assertEquals(0,quota(owner));assertEquals(1,attempts(owner));assertTrue(jobs.claimNext().isEmpty());
    }

    @Test
    void leaseExpiryAfterJournalEntryNeverReplaysTheProviderCall() {
        configureBudget(1000,1000);
        long owner=user(), trip=trip(owner);
        var job=enqueue(owner,trip,key());var claim=jobs.claimNext().orElseThrow();
        new ProviderCallContext(owner,job.jobId(),claim.attempt()).run(()->{
            jobs.requireCurrent(job.jobId());
            gate().execute(ProviderOperation.DGIS_PLACES,()->"test-only");
        });
        jdbc.update("UPDATE ai_generation_jobs SET lease_expires_at=(NOW() AT TIME ZONE 'UTC')-interval '1 second' WHERE id=?",job.jobId());
        assertTrue(jobs.failExpired(job.jobId(),trip));
        var done=jobs.getOwned(owner,job.jobId());
        assertEquals(AiJobStatus.DEAD,done.getStatus());
        assertTrue(done.getErrorMessage().startsWith("PROVIDER_CALL_ALREADY_SENT"));
        assertTrue(jobs.claimNext().isEmpty());assertEquals(1,callCount());assertEquals(0,quota(owner));
    }

    @Test
    void rollbackDoesNotLeaveTaskOrQuotaAndCascadeDeleteRefundsPending() {
        long owner = user(), trip = trip(owner);
        String key = key();
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            enqueue(owner, trip, key);
            throw new IllegalStateException("rollback");
        }));
        assertEquals(0, quota(owner));
        assertEquals(0, attempts(owner));
        assertTrue(jobs.claimNext().isEmpty());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_records", Long.class));
        enqueue(owner, trip, key);
        assertEquals(1, quota(owner));
        jdbc.update("DELETE FROM trips WHERE id = ?", trip);
        assertEquals(0, quota(owner));
        assertEquals(1, attempts(owner));
    }

    @Test
    void failedGenerationReturnsOnlyResultQuotaUpToAttemptLimit() {
        long owner = user(), trip = trip(owner);
        for (int i = 1; i <= 5; i++) {
            String idempotencyKey = key();
            var job = enqueue(owner, trip, idempotencyKey);
            assertEquals(job.jobId(), jobs.claimNext().orElseThrow().id());
            assertEquals(1, quota(owner));
            jobs.fail(job.jobId(), "TEST");
            jobs.fail(job.jobId(), "TEST duplicate");
            assertEquals(job, enqueue(owner, trip, idempotencyKey));
            assertEquals(0, quota(owner));
            assertEquals(i, attempts(owner));
        }
        var error = assertThrows(QuotaExceededException.class, () -> enqueue(owner, trip, key()));
        assertEquals(QuotaType.FULL_GENERATION_ATTEMPTS, error.getType());
        assertEquals(5, attempts(owner));
        assertEquals(0, results(owner));
    }

    private ItineraryApplyService.PreparedRoute prepared(boolean partial) {
        var catalog = new ru.shturmanai.integration.catalog.CatalogPlace("test-dgis-id", "Музей",
                "Тестовая улица, 1", new java.math.BigDecimal("55.790000"), new java.math.BigDecimal("49.100000"),
                null, null, List.of("Музеи"), List.of(), "branch");
        var point = new AiRouteValidator.ValidPoint(ru.shturmanai.entity.PointType.ATTRACTION,
                catalog.name(), catalog.address(), catalog.latitude(), catalog.longitude(),
                java.time.LocalTime.of(10, 0), java.time.LocalTime.of(11, 30), 90,
                null, null, null, null, catalog.externalId());
        var days = List.of(new AiRouteValidator.ValidDay(LocalDate.of(2027, 5, 10), "День 1", "План", List.of(point)));
        var route = new AiRouteValidator.ValidatedRoute(days, List.of(), partial ? List.of("TEST_PARTIAL") : List.of());
        return new ItineraryApplyService.PreparedRoute(route, Map.of(catalog.externalId(), catalog),
                LocalDateTime.now(ZoneOffset.UTC));
    }

    @Test
    void committedSuccessAndPartialUseResultSlotsAndRejectedAdmissionIsFree() {
        long owner = user();
        var apply = app.getBean(ItineraryApplyService.class);
        long firstTrip = trip(owner);
        var first = enqueue(owner, firstTrip, key());
        assertEquals(first.jobId(), jobs.claimNext().orElseThrow().id());
        apply.apply(first.jobId(), "{}", SelectionMode.AI, null, prepared(false));
        assertEquals(AiJobStatus.SUCCEEDED, jobs.getOwned(owner, first.jobId()).getStatus());
        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*) FROM route_points p JOIN day_plans d ON d.id=p.day_plan_id
                WHERE d.trip_id=? AND p.dgis_id='test-dgis-id' AND p.catalog_verified_at IS NOT NULL
                  AND p.name='Музей' AND p.cost_estimate IS NULL AND p.latitude=55.79 AND p.longitude=49.10
                """, Long.class, firstTrip));
        var second = enqueue(owner, trip(owner), key());
        assertEquals(second.jobId(), jobs.claimNext().orElseThrow().id());
        apply.apply(second.jobId(), "{}", SelectionMode.AI, null, prepared(true));
        assertEquals(AiJobStatus.PARTIAL, jobs.getOwned(owner, second.jobId()).getStatus());
        long thirdTrip = trip(owner);
        var denied = assertThrows(QuotaExceededException.class, () -> enqueue(owner, thirdTrip, key()));
        assertEquals(QuotaType.FULL_GENERATION, denied.getType());
        assertEquals(2, attempts(owner));
        assertEquals(2, results(owner));
        assertEquals(2, quota(owner));
        var state = app.getBean(QuotaService.class).generationState(owner);
        assertEquals(2, state.resultsApplied());
        assertEquals(0, state.activeReservations());
        assertEquals(0, state.legacyOccupiedSlots());
    }

    @Test
    void catalogPlanPersistsCanonicalPointAndChatCannotReplaceItWithUnverifiedObject() {
        long owner = user(), trip = trip(owner);
        var job = enqueue(owner, trip, key());
        var claim = jobs.claimNext().orElseThrow();
        var json = app.getBean(tools.jackson.databind.json.JsonMapper.class);
        var request = json.readValue(claim.payload(), ru.shturmanai.ai.RouteGenerationRequest.class);
        var catalog = List.of(new ru.shturmanai.integration.catalog.CatalogPlace(
                "real-id", "Музей", "Адрес", new java.math.BigDecimal("55.790000"),
                new java.math.BigDecimal("49.100000"), null, null, List.of("Музеи"), List.of(), "branch"));
        var raw = app.getBean(ru.shturmanai.ai.ServerRulesRouteBuilder.class).build(request, catalog, SelectionMode.AI);
        var applier = app.getBean(ItineraryApplyService.class);
        assertThrows(ru.shturmanai.ai.AiResponseException.class,
                () -> applier.prepare(job.jobId(), raw.replace("real-id", "invented-id"), request, catalog));
        var prepared = applier.prepare(job.jobId(), raw, request, catalog);
        applier.apply(job.jobId(), raw, SelectionMode.AI, null, prepared);
        assertEquals(AiJobStatus.PARTIAL, jobs.getOwned(owner, job.jobId()).getStatus());
        long pointId = jdbc.queryForObject("""
                SELECT p.id FROM route_points p JOIN day_plans d ON d.id=p.day_plan_id WHERE d.trip_id=?
                """, Long.class, trip);
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM day_plans WHERE trip_id=?", Long.class, trip));
        assertEquals("real-id", jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?", String.class, pointId));
        var chat = app.getBean(ru.shturmanai.service.ChatStore.class);
        var change = new ru.shturmanai.ai.ChatResponse.PointChange(pointId, "Вымышленное место", null,
                "Вымышленный адрес", null, null, null, null, null, null, false);
        var proposal = chat.saveAiReply(trip, null, new ru.shturmanai.ai.ChatResponse("Замена", List.of(change)));
        var result = chat.applyProposal(owner, trip, proposal.getId(), null);
        assertEquals(1, result.get("rejectedChanges"));
        assertEquals("Музей", jdbc.queryForObject("SELECT name FROM route_points WHERE id=?", String.class, pointId));
        assertEquals("real-id", jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?", String.class, pointId));
    }

    private ru.shturmanai.integration.catalog.CatalogPlace planningPlace(String id) {
        return new ru.shturmanai.integration.catalog.CatalogPlace(id, "Музей " + id, "Адрес",
                new java.math.BigDecimal("55.790000"), new java.math.BigDecimal("49.100000"),
                null, null, List.of("Музеи"), List.of(), "branch");
    }

    private void applyCatalogJob(long owner, GenerateJobResponse job,
                                 List<ru.shturmanai.integration.catalog.CatalogPlace> catalog) {
        var claim = jobs.claimNext().orElseThrow();
        assertEquals(job.jobId(), claim.id());
        var json = app.getBean(tools.jackson.databind.json.JsonMapper.class);
        var request = json.readValue(claim.payload(), ru.shturmanai.ai.RouteGenerationRequest.class);
        var raw = app.getBean(ru.shturmanai.ai.ServerRulesRouteBuilder.class).build(request, catalog, SelectionMode.AI);
        var apply = app.getBean(ItineraryApplyService.class);
        var prepared = apply.prepare(job.jobId(), raw, request, catalog);
        apply.apply(job.jobId(), raw, SelectionMode.AI, null, prepared);
        assertEquals(AiJobStatus.PARTIAL, jobs.getOwned(owner, job.jobId()).getStatus());

        // Сравниваем исходное локальное время с TIME в PostgreSQL и повторным чтением через Hibernate.
        var points = app.getBean(ru.shturmanai.repository.RoutePointRepository.class);
        long tripId = jobs.getOwned(owner, job.jobId()).getTripId();
        for (var day : prepared.route().days()) {
            for (var expected : day.points()) {
                long id = pointId(tripId, expected.dgisId());
                assertEquals(expected.start(), jdbc.queryForObject("SELECT start_time FROM route_points WHERE id=?",
                        (rs, row) -> rs.getObject(1, LocalTime.class), id));
                assertEquals(expected.end(), jdbc.queryForObject("SELECT end_time FROM route_points WHERE id=?",
                        (rs, row) -> rs.getObject(1, LocalTime.class), id));
                var stored = points.findById(id).orElseThrow();
                assertEquals(expected.start(), stored.getStartTime());
                assertEquals(expected.end(), stored.getEndTime());
            }
        }
    }

    @Test
    void incompleteFullRegenerationKeepsPreviousUnbuiltDate() {
        long owner=user(), trip=trip(owner);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("old-a"),planningPlace("old-b")));
        long oldDay=dayIds(trip).getLast(), oldPoint=pointsOfDay(oldDay).getFirst();
        String snapshot=pointSnapshot(oldPoint);
        var next=itinerary.startGeneration(owner,trip,new GenerateItineraryRequest(true,routeVersion(trip),null),key());
        var claim=jobs.claimNext().orElseThrow();
        assertEquals(next.jobId(),claim.id());
        var json=app.getBean(tools.jackson.databind.json.JsonMapper.class);
        var request=json.readValue(claim.payload(),ru.shturmanai.ai.RouteGenerationRequest.class);
        var catalog=List.of(planningPlace("new-first"));
        var raw=app.getBean(ru.shturmanai.ai.ServerRulesRouteBuilder.class).buildByDay(
                request,Map.of(request.startDate(),catalog),SelectionMode.AI,List.of());
        var apply=app.getBean(ItineraryApplyService.class);
        apply.apply(next.jobId(),raw,SelectionMode.AI,null,apply.prepare(next.jobId(),raw,request,catalog));
        assertEquals(AiJobStatus.PARTIAL,jobs.getOwned(owner,next.jobId()).getStatus());
        assertEquals(oldDay,dayIds(trip).getLast());
        assertEquals(snapshot,pointSnapshot(oldPoint));
        assertEquals(2,dayIds(trip).size());
        assertTrue(jobs.warningsOf(jobs.getOwned(owner,next.jobId())).stream().anyMatch(w->w.startsWith("DATA_STALE")));
        assertNotNull(pointId(trip,"new-first"));
    }

    @Test
    void openingHoursProposalIsFreeAndRefreshPreservesVisitOnClosureOrOutage() {
        long owner=user(), trip=trip(owner);
        var date=LocalDate.now(java.time.ZoneId.of("Europe/Moscow")).plusDays(1);
        jdbc.update("UPDATE trips SET start_date=?,end_date=? WHERE id=?",date,date.plusDays(1),trip);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(planningPlace("hours-place")));
        long point=pointId(trip,"hours-place");
        var old=app.getBean(ru.shturmanai.repository.RoutePointRepository.class).findById(point).orElseThrow();
        var mock=org.mockito.Mockito.mock(ru.shturmanai.service.PlaceSearchService.class);
        var service=new ru.shturmanai.service.OpeningHoursRefreshService(app.getBean(ru.shturmanai.service.TripService.class),
                app.getBean(ru.shturmanai.repository.TripRepository.class),app.getBean(ru.shturmanai.repository.DayPlanRepository.class),
                app.getBean(ru.shturmanai.repository.RoutePointRepository.class),app.getBean(ru.shturmanai.repository.AiGenerationJobRepository.class),
                mock,app.getBean(PlatformTransactionManager.class));
        var first=service.proposal(owner,trip);
        assertEquals(List.of(point),first.points().stream().map(ru.shturmanai.service.OpeningHoursRefreshService.Item::pointId).toList());
        org.mockito.Mockito.verifyNoInteractions(mock);
        assertThrows(RouteChangedException.class,()->service.refresh(owner,trip,
                new ru.shturmanai.service.OpeningHoursRefreshService.Request(first.routeVersion()-1,List.of(point),true)));
        org.mockito.Mockito.verifyNoInteractions(mock);
        org.mockito.Mockito.when(mock.verifiedPlace(org.mockito.ArgumentMatchers.eq(owner),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("hours-place")))
                .thenThrow(new ru.shturmanai.exception.ExternalServiceException("TEST_TIMEOUT"));
        var result=service.refresh(owner,trip,new ru.shturmanai.service.OpeningHoursRefreshService.Request(first.routeVersion(),List.of(point),true));
        assertEquals("DATA_STALE",result.points().getFirst().status());
        assertEquals(first.routeVersion(),result.routeVersion());assertNull(result.points().getFirst().checkedAt());
        org.mockito.Mockito.reset(mock);
        var catalog=planningPlace("hours-place");
        var hours=new ru.shturmanai.integration.catalog.CatalogOpeningHours(Map.of(),Map.of(date,List.of()),null,null);
        var closed=new ru.shturmanai.integration.catalog.CatalogPlace(catalog.externalId(),catalog.name(),catalog.address(),catalog.latitude(),catalog.longitude(),
                catalog.rating(),catalog.reviewsCount(),catalog.rubrics(),catalog.photos(),catalog.type(),hours);
        org.mockito.Mockito.when(mock.verifiedPlace(org.mockito.ArgumentMatchers.eq(owner),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("hours-place")))
                .thenReturn(closed);
        result=service.refresh(owner,trip,new ru.shturmanai.service.OpeningHoursRefreshService.Request(first.routeVersion(),List.of(point),true));
        assertEquals("WORKING_HOURS_MISMATCH",result.points().getFirst().status());
        assertNotNull(result.points().getFirst().checkedAt());assertTrue(result.routeVersion()>first.routeVersion());
        var preserved=app.getBean(ru.shturmanai.repository.RoutePointRepository.class).findById(point).orElseThrow();
        assertEquals(old.getStartTime(),preserved.getStartTime());assertEquals(old.getEndTime(),preserved.getEndTime());
        assertEquals(old.getCostEstimate(),preserved.getCostEstimate());assertEquals(old.getCatalogVerifiedAt(),preserved.getCatalogVerifiedAt());
        assertTrue(service.proposal(owner,trip).points().isEmpty());
        org.mockito.Mockito.verify(mock,org.mockito.Mockito.times(1)).verifiedPlace(org.mockito.ArgumentMatchers.eq(owner),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("hours-place"));
    }

    private long routeVersion(long trip) {
        return jdbc.queryForObject("SELECT version FROM trips WHERE id=?", Long.class, trip);
    }

    private long pointId(long trip, String dgisId) {
        return jdbc.queryForObject("""
                SELECT p.id FROM route_points p JOIN day_plans d ON d.id=p.day_plan_id
                WHERE d.trip_id=? AND p.dgis_id=?
                """, Long.class, trip, dgisId);
    }

    @Test
    void replacementKeepsOtherPointsAndRejectsStaleRequiredAndVisitedChanges() {
        long owner = user(), trip = trip(owner);
        applyCatalogJob(owner, enqueue(owner, trip, key()), List.of(planningPlace("a"), planningPlace("b"), planningPlace("c")));
        long point = pointId(trip, "a"), neighbor = pointId(trip, "b");
        var writer = app.getBean(ru.shturmanai.service.CatalogPointWriter.class);
        long version = routeVersion(trip);
        var replace = new ru.shturmanai.dto.request.ReplacePointRequest(version, "new", false);
        var result = writer.replace(owner, trip, point, replace, planningPlace("new"));
        assertEquals(point, result.id());
        assertEquals("new", result.dgisId());
        assertEquals(neighbor, pointId(trip, "b"));
        assertNull(result.costEstimate());
        assertTrue(routeVersion(trip) > version);
        assertThrows(RouteChangedException.class, () -> writer.replace(owner, trip, point, replace, planningPlace("new")));
        writer.updateFlags(owner, trip, point, new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip), true, null));
        assertThrows(ru.shturmanai.exception.ConflictException.class, () -> writer.replace(owner, trip, point,
                new ru.shturmanai.dto.request.ReplacePointRequest(routeVersion(trip), "other", false), planningPlace("other")));
        writer.updateFlags(owner, trip, point, new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip), false, true));
        assertEquals(List.of("new"), jobs.visitedIds(owner, List.of("new", "other")));
        assertTrue(jobs.visitedIds(user(), List.of("new")).isEmpty());
        assertThrows(ru.shturmanai.exception.ConflictException.class, () ->
                itinerary.startGeneration(owner, trip,
                        new GenerateItineraryRequest(true, routeVersion(trip), null), key()));
    }

    @Test
    void regenerationKeepsRequiredPlaceFlagAndCommitsArrivalDepartureOnlyWithResult() {
        long owner = user(), trip = trip(owner);
        applyCatalogJob(owner, enqueue(owner, trip, key()), List.of(planningPlace("required")));
        var writer = app.getBean(ru.shturmanai.service.CatalogPointWriter.class);
        writer.updateFlags(owner, trip, pointId(trip, "required"),
                new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip), true, null));
        var planning = new GenerateItineraryRequest.PlanningRequest(java.time.LocalTime.of(12, 0),
                java.time.LocalTime.of(16, 0), List.of(), false);
        var next = itinerary.startGeneration(owner, trip,
                new GenerateItineraryRequest(true, routeVersion(trip), null, planning), key());
        assertNull(jdbc.queryForObject("SELECT arrival_time FROM trips WHERE id=?",
                (rs, row) -> rs.getObject(1, LocalTime.class), trip));
        assertNull(jdbc.queryForObject("SELECT departure_time FROM trips WHERE id=?",
                (rs, row) -> rs.getObject(1, LocalTime.class), trip));
        applyCatalogJob(owner, next, List.of(planningPlace("required"), planningPlace("other")));
        assertEquals(planning.arrivalTime(), jdbc.queryForObject("SELECT arrival_time FROM trips WHERE id=?",
                (rs, row) -> rs.getObject(1, LocalTime.class), trip));
        assertEquals(planning.departureTime(), jdbc.queryForObject("SELECT departure_time FROM trips WHERE id=?",
                (rs, row) -> rs.getObject(1, LocalTime.class), trip));
        var storedTrip = app.getBean(ru.shturmanai.repository.TripRepository.class).findById(trip).orElseThrow();
        assertEquals(planning.arrivalTime(), storedTrip.getArrivalTime());
        assertEquals(planning.departureTime(), storedTrip.getDepartureTime());
        assertTrue(jdbc.queryForObject("SELECT required_place FROM route_points WHERE id=?", Boolean.class, pointId(trip, "required")));
        assertEquals(2, results(owner));
    }

    private List<Long> dayIds(long trip) {
        return jdbc.queryForList("SELECT id FROM day_plans WHERE trip_id=? ORDER BY day_number", Long.class, trip);
    }

    private List<Long> pointsOfDay(long dayId) {
        return jdbc.queryForList("SELECT id FROM route_points WHERE day_plan_id=? ORDER BY order_index", Long.class, dayId);
    }

    private String pointSnapshot(long id) {
        return jdbc.queryForObject("SELECT row_to_json(p)::text FROM route_points p WHERE id=?", String.class, id);
    }

    private int partialUsed(long owner, String period, String metric) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(value),0)::int FROM usage_counters WHERE scope='USER' AND subject_id=? AND period_type=? AND metric=?",
                Integer.class, owner, period, metric);
    }

    @Test
    void partialRebuildKeepsDaysExpensesProtectedVisitsManualTransportAndFullQuota() {
        long owner = user(), trip = trip(owner);
        applyCatalogJob(owner, enqueue(owner, trip, key()), List.of(planningPlace("a"), planningPlace("b"),
                planningPlace("c"), planningPlace("d"), planningPlace("e"), planningPlace("f"),
                planningPlace("g"), planningPlace("h")));
        var dayIds = dayIds(trip);
        var first = pointsOfDay(dayIds.getFirst());
        var second = pointsOfDay(dayIds.getLast());
        assertEquals(4, first.size());
        var writer = app.getBean(ru.shturmanai.service.CatalogPointWriter.class);
        writer.updateFlags(owner, trip, first.get(0),
                new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip), null, true));
        writer.updateFlags(owner, trip, first.get(1),
                new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip), null, null, true));
        app.getBean(ru.shturmanai.service.RoutePointService.class).updateTransport(owner, trip, first.get(1),
                new ru.shturmanai.dto.request.UpdateTransportRequest(ru.shturmanai.ai.TransportMode.WALK, 1,
                        java.math.BigDecimal.ZERO, "Ручной переезд"));
        writer.updateFlags(owner, trip, first.get(2),
                new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip), true, null));
        long expense = jdbc.queryForObject("""
                INSERT INTO expenses(trip_id,day_plan_id,category,amount,created_by,created_at,updated_at)
                VALUES (?,?,'TICKETS',350,?,NOW(),NOW()) RETURNING id
                """, Long.class, trip, dayIds.getFirst(), owner);
        List<String> protectedBefore = first.subList(0, 3).stream().map(this::pointSnapshot).toList();
        List<String> untouchedBefore = second.stream().map(this::pointSnapshot).toList();
        long ver = routeVersion(trip);
        var request = new ru.shturmanai.dto.request.PartialRebuildRequest(ver, List.of(dayIds.getFirst()));
        String idem = key();
        var job = itinerary.startPartialRebuild(owner, trip, request, idem);
        assertEquals("PARTIAL", job.jobType());
        assertEquals(job.jobId(), itinerary.startPartialRebuild(owner, trip, request, idem).jobId());
        assertEquals(1, partialUsed(owner, "DAY", "PARTIAL_REBUILD"));
        assertEquals(1, partialUsed(owner, "MONTH", "PARTIAL_REBUILD"));
        assertEquals(1, quota(owner));
        assertNull(jobs.getOwned(owner, job.jobId()).getReservedQuotaDay());
        assertEquals(job.jobId(), jobs.claimNext().orElseThrow().id());

        String otherDayId = jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?", String.class, second.getFirst());
        app.getBean(ItineraryApplyService.class).applyPartial(job.jobId(), SelectionMode.SERVER_RULES, null,
                List.of(planningPlace(otherDayId), planningPlace("new")));
        assertEquals(AiJobStatus.SUCCEEDED, jobs.getOwned(owner, job.jobId()).getStatus());
        assertEquals(dayIds, dayIds(trip));
        assertEquals(first, pointsOfDay(dayIds.getFirst()));
        assertEquals(protectedBefore, first.subList(0, 3).stream().map(this::pointSnapshot).toList());
        assertEquals(untouchedBefore, second.stream().map(this::pointSnapshot).toList());
        assertEquals("new", jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?", String.class, first.getLast()));
        assertEquals(dayIds.getFirst(), jdbc.queryForObject("SELECT day_plan_id FROM expenses WHERE id=?", Long.class, expense));
        assertTrue(routeVersion(trip) > ver);
        assertEquals(1, results(owner));
        assertEquals(job.jobId(), itinerary.startPartialRebuild(owner, trip, request, idem).jobId());
        assertEquals(1, partialUsed(owner, "DAY", "PARTIAL_REBUILD"));
    }

    @Test
    void partialRejectsForeignDaysAndStaleVersionWithoutConsumption() {
        long owner = user(), trip = trip(owner);
        applyCatalogJob(owner, enqueue(owner, trip, key()), List.of(planningPlace("a"), planningPlace("b")));
        var day = dayIds(trip).getFirst();
        assertThrows(RouteChangedException.class, () -> itinerary.startPartialRebuild(owner, trip,
                new ru.shturmanai.dto.request.PartialRebuildRequest(routeVersion(trip) + 1, List.of(day)), key()));
        assertThrows(ru.shturmanai.exception.NotFoundException.class, () -> itinerary.startPartialRebuild(owner, trip,
                new ru.shturmanai.dto.request.PartialRebuildRequest(routeVersion(trip), List.of(Long.MAX_VALUE)), key()));
        assertThrows(BadRequestException.class, () -> itinerary.startPartialRebuild(owner, trip,
                new ru.shturmanai.dto.request.PartialRebuildRequest(routeVersion(trip), List.of(day, day)), key()));
        assertEquals(0, partialUsed(owner, "DAY", "PARTIAL_REBUILD"));
        var job = itinerary.startPartialRebuild(owner, trip,
                new ru.shturmanai.dto.request.PartialRebuildRequest(routeVersion(trip), List.of(day)), key());
        jobs.claimNext().orElseThrow();
        long point = pointsOfDay(day).getFirst();
        var snapshot = pointSnapshot(point);
        jdbc.update("UPDATE trips SET version=version+1 WHERE id=?", trip);
        app.getBean(ItineraryApplyService.class).applyPartial(job.jobId(), SelectionMode.AI, null, List.of(planningPlace("new")));
        assertEquals(AiJobStatus.FAILED, jobs.getOwned(owner, job.jobId()).getStatus());
        assertEquals(snapshot, pointSnapshot(point));
        assertEquals(1, partialUsed(owner, "DAY", "PARTIAL_REBUILD"));
        assertEquals(1, quota(owner));
    }

    @Test
    void partialWithoutSafeReplacementPreservesRouteAndCountsOnlyAcceptedAttempt() {
        long owner = user(), trip = trip(owner);
        applyCatalogJob(owner, enqueue(owner, trip, key()), List.of(planningPlace("a"), planningPlace("b")));
        long day = dayIds(trip).getFirst(), id = pointsOfDay(day).getFirst(), version = routeVersion(trip);
        String snapshot = pointSnapshot(id);
        var job = itinerary.startPartialRebuild(owner, trip,
                new ru.shturmanai.dto.request.PartialRebuildRequest(version, List.of(day)), key());
        jobs.claimNext().orElseThrow();
        var error = assertThrows(ru.shturmanai.ai.AiResponseException.class,
                () -> app.getBean(ItineraryApplyService.class).applyPartial(job.jobId(), SelectionMode.AI,
                        null, List.of(planningPlace("a"), planningPlace("b"))));
        jobs.fail(job.jobId(), error.getMessage());
        assertEquals(AiJobStatus.FAILED, jobs.getOwned(owner, job.jobId()).getStatus());
        assertEquals(snapshot, pointSnapshot(id));
        assertEquals(version, routeVersion(trip));
        assertEquals(1, partialUsed(owner, "DAY", "PARTIAL_REBUILD"));
        assertEquals(1, partialUsed(owner, "MONTH", "PARTIAL_REBUILD"));
    }

    @Test
    void partialCanApplyOneSelectedDayWithoutChangingProtectedDay() {
        long owner = user(), trip = trip(owner);
        applyCatalogJob(owner, enqueue(owner, trip, key()), List.of(planningPlace("a"), planningPlace("b")));
        var days = dayIds(trip);
        long first = pointsOfDay(days.getFirst()).getFirst(), second = pointsOfDay(days.getLast()).getFirst();
        app.getBean(ru.shturmanai.service.CatalogPointWriter.class).updateFlags(owner, trip, second,
                new ru.shturmanai.dto.request.UpdatePointFlagsRequest(routeVersion(trip), null, null, true));
        String oldSecond = pointSnapshot(second);
        var job = itinerary.startPartialRebuild(owner, trip,
                new ru.shturmanai.dto.request.PartialRebuildRequest(routeVersion(trip), days), key());
        jobs.claimNext().orElseThrow();
        app.getBean(ItineraryApplyService.class).applyPartial(job.jobId(), SelectionMode.SERVER_RULES,
                null, List.of(planningPlace("new")));
        assertEquals(AiJobStatus.PARTIAL, jobs.getOwned(owner, job.jobId()).getStatus());
        assertEquals(oldSecond, pointSnapshot(second));
        assertEquals("new", jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?", String.class, first));
        assertEquals(days, dayIds(trip));
        assertTrue(jobs.warningsOf(jobs.getOwned(owner, job.jobId())).stream().anyMatch(w -> w.startsWith("DAY_UNCHANGED")));
    }

    @Test
    void partialQuotaSeparatesDailyMonthlyAndTravelReserve() {
        long owner = user();
        var service = app.getBean(QuotaService.class);
        for (var entry : Map.of("partial-rebuild-per-day", "3", "partial-rebuild-per-month", "1",
                "reserve-rebuild-per-day", "1").entrySet()) {
            jdbc.update("""
                    INSERT INTO app_settings(key,value,value_type,version,updated_at)
                    VALUES (?,?,'STRING',1,NOW()) ON CONFLICT(key) DO UPDATE SET value=excluded.value
                    """, "app.quotas."+entry.getKey(), entry.getValue());
        }
        tx.executeWithoutResult(status -> service.consumePartialRebuild(owner, false));
        assertThrows(QuotaExceededException.class, () -> tx.executeWithoutResult(status -> service.consumePartialRebuild(owner, false)));
        assertEquals(1, partialUsed(owner, "DAY", "PARTIAL_REBUILD"));
        tx.executeWithoutResult(status -> service.consumePartialRebuild(owner, true));
        assertEquals(1, partialUsed(owner, "DAY", "PARTIAL_REBUILD_RESERVE"));
        assertEquals(1, partialUsed(owner, "DAY", "PARTIAL_REBUILD"));
        assertEquals(1, partialUsed(owner, "MONTH", "PARTIAL_REBUILD"));
        assertThrows(QuotaExceededException.class, () -> tx.executeWithoutResult(status -> service.consumePartialRebuild(owner, true)));
        assertEquals(0, quota(owner));
        long other = user();
        jdbc.update("UPDATE app_settings SET value='1' WHERE key='app.quotas.partial-rebuild-per-day'");
        jdbc.update("UPDATE app_settings SET value='3' WHERE key='app.quotas.partial-rebuild-per-month'");
        tx.executeWithoutResult(status -> service.consumePartialRebuild(other, false));
        assertThrows(QuotaExceededException.class, () -> tx.executeWithoutResult(status -> service.consumePartialRebuild(other, false)));
        assertEquals(1, partialUsed(other, "DAY", "PARTIAL_REBUILD"));
        assertEquals(1, partialUsed(other, "MONTH", "PARTIAL_REBUILD"));
    }

    private ru.shturmanai.service.WeatherRebuildService weatherRebuild(
            ru.shturmanai.integration.weather.WeatherClient weather,
            ru.shturmanai.integration.catalog.DgisCatalogClient catalog) {
        return new ru.shturmanai.service.WeatherRebuildService(
                app.getBean(ru.shturmanai.service.WeatherPreviewStore.class),app.getBean(ru.shturmanai.service.TripService.class),
                weather,catalog,app.getBean(ru.shturmanai.service.auth.AccountRiskService.class),idempotency,
                app.getBean(ru.shturmanai.service.SwitchService.class),app.getBean(ru.shturmanai.service.SettingsService.class),
                app.getBean(ru.shturmanai.service.QueueGuard.class),jobs,app.getBean(tools.jackson.databind.json.JsonMapper.class),25,
                app.getBean(ru.shturmanai.service.PlannerProfileService.class));
    }

    private ru.shturmanai.integration.catalog.CatalogPlace weatherPlace(String id,String rubric,
                                                                       ru.shturmanai.integration.catalog.CatalogOpeningHours hours) {
        return new ru.shturmanai.integration.catalog.CatalogPlace(id,rubric+" "+id,"Адрес",
                new java.math.BigDecimal("55.790000"),new java.math.BigDecimal("49.100000"),null,null,
                List.of(rubric),List.of(),"branch",hours);
    }

    private LocalDate weatherTrip(long owner,long trip) {
        var date=LocalDate.now(java.time.ZoneId.of("Europe/Moscow")).plusDays(1);
        jdbc.update("UPDATE trips SET start_date=?,end_date=? WHERE id=?",date,date.plusDays(1),trip);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(weatherPlace("a-park","Парки",null),
                weatherPlace("b-museum","Музеи",null)));
        return date;
    }

    private ru.shturmanai.integration.weather.WeatherForecast rainyForecast(LocalDate day) {
        var hours=new ArrayList<ru.shturmanai.integration.weather.WeatherForecast.HourForecast>();
        for(int d=0;d<2;d++) for(int h=0;h<24;h++)
            hours.add(new ru.shturmanai.integration.weather.WeatherForecast.HourForecast(day.plusDays(d).atTime(h,0),
                    java.math.BigDecimal.valueOf(18),java.math.BigDecimal.valueOf(2),90,java.math.BigDecimal.valueOf(10),63));
        return new ru.shturmanai.integration.weather.WeatherForecast("Open-Meteo",day,day.plusDays(1),List.of(),"Europe/Moscow",hours);
    }

    private ru.shturmanai.integration.catalog.CatalogPlace indoorWeatherAlternative(LocalDate day) {
        return weatherPlace("new-library","Библиотеки",
                new ru.shturmanai.integration.catalog.CatalogOpeningHours(Map.of(),Map.of(day,List.of(
                        new ru.shturmanai.integration.catalog.CatalogOpeningHours.Interval(0,1440))),null,null));
    }

    @Test
    void weatherPreviewIsReadOnlyAndConfirmedJobUsesExactlyStoredAlternativeWithoutProviderCalls() {
        long owner=user(), trip=trip(owner);
        LocalDate date=weatherTrip(owner,trip);
        long version=routeVersion(trip);
        long park=pointId(trip,"a-park"), museum=pointId(trip,"b-museum");
        String before=pointSnapshot(park), unaffected=pointSnapshot(museum);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        var ai=org.mockito.Mockito.mock(ru.shturmanai.ai.AiClient.class);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("Europe/Moscow")))
                .thenReturn(rainyForecast(date));
        org.mockito.Mockito.when(catalog.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(indoorWeatherAlternative(date)));
        var service=weatherRebuild(weather,catalog);
        var request=new ru.shturmanai.dto.request.WeatherRebuildRequest(version);
        String previewKey=key();
        var preview=service.preview(owner,trip,request,previewKey);
        assertTrue(preview.forecastAvailable());
        assertEquals(1,preview.risks().size());
        assertEquals(park,preview.risks().getFirst().pointId());
        assertEquals(1,preview.alternatives().size());
        assertEquals("new-library",preview.alternatives().getFirst().dgisId());
        assertEquals(before,pointSnapshot(park));
        assertEquals(version,routeVersion(trip));
        assertEquals(preview.previewId(),service.find(owner,trip).previewId());
        assertEquals(preview.previewId(),service.preview(owner,trip,request,previewKey).previewId());
        assertEquals(preview.previewId(),service.preview(owner,trip,request,key()).previewId());
        assertEquals(1,counter(owner,"WEATHER_ADVICE"));
        org.mockito.Mockito.verify(weather,org.mockito.Mockito.times(1)).getLocalForecast(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verify(catalog,org.mockito.Mockito.times(2)).search(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());

        var profiles=app.getBean(ru.shturmanai.service.PlannerProfileService.class);
        profiles.change(catalogOperator(),1,rankingProfile(),"После погодного предложения");
        String confirmKey=key();
        var job=service.confirm(owner,trip,preview.previewId(),request,confirmKey);
        assertEquals("PARTIAL",job.jobType());
        assertEquals(1L,job.plannerProfileVersion());
        assertEquals(before,pointSnapshot(park));
        assertEquals(job.jobId(),service.confirm(owner,trip,preview.previewId(),request,confirmKey).jobId());
        assertThrows(RouteChangedException.class,() -> service.confirm(owner,trip,preview.previewId(),request,key()));
        assertEquals(1,partialUsed(owner,"DAY","PARTIAL_REBUILD"));
        org.mockito.Mockito.clearInvocations(weather,catalog);
        // Обычный worker, но mock-поставщики: любое повторное обращение обнаружится.
        new ru.shturmanai.ai.AiJobRunner(jobs,app.getBean(ItineraryApplyService.class),ai,weather,catalog,
                app.getBean(ru.shturmanai.ai.ServerRulesRouteBuilder.class),app.getBean(ru.shturmanai.service.SwitchService.class),
                true,app.getBean(tools.jackson.databind.json.JsonMapper.class),25,travelerProfiles(),app.getBean(ru.shturmanai.service.GroupInterestService.class)).runNext();
        org.mockito.Mockito.verifyNoInteractions(weather,catalog,ai);
        assertEquals(AiJobStatus.SUCCEEDED,jobs.getOwned(owner,job.jobId()).getStatus());
        assertEquals("new-library",jdbc.queryForObject("SELECT dgis_id FROM route_points WHERE id=?",String.class,park));
        assertEquals("INDOOR",jdbc.queryForObject("SELECT exposure FROM route_points WHERE id=?",String.class,park));
        assertEquals(unaffected,pointSnapshot(museum));
        assertEquals(1,results(owner));
    }

    @Test
    void unavailableHourlyForecastDoesNotSearchPlacesOrPermitConfirmation() {
        long owner=user(),trip=trip(owner);
        weatherTrip(owner,trip);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        var service=weatherRebuild(weather,catalog);
        var request=new ru.shturmanai.dto.request.WeatherRebuildRequest(routeVersion(trip));
        var preview=service.preview(owner,trip,request,key());
        assertFalse(preview.forecastAvailable());
        assertTrue(preview.alternatives().isEmpty());
        assertThrows(ru.shturmanai.exception.ConflictException.class,
                () -> service.confirm(owner,trip,preview.previewId(),request,key()));
        org.mockito.Mockito.verifyNoInteractions(catalog);
        assertEquals(0,partialUsed(owner,"DAY","PARTIAL_REBUILD"));
    }

    @Test
    void weatherPreviewRejectsStaleVersionAndExpiredSnapshotBeforePartialQuota() {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(rainyForecast(date));
        org.mockito.Mockito.when(catalog.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(indoorWeatherAlternative(date)));
        var service=weatherRebuild(weather,catalog);
        long version=routeVersion(trip);
        var request=new ru.shturmanai.dto.request.WeatherRebuildRequest(version);
        var preview=service.preview(owner,trip,request,key());
        assertFalse(preview.alternatives().isEmpty());
        jdbc.update("UPDATE weather_rebuild_previews SET claimed_at=now()-interval '2 hours',expires_at=now()-interval '1 hour' WHERE trip_id=?",trip);
        assertThrows(RouteChangedException.class,() -> service.confirm(owner,trip,preview.previewId(),request,key()));
        jdbc.update("UPDATE weather_rebuild_previews SET expires_at=now()+interval '1 hour' WHERE trip_id=?",trip);
        jdbc.update("UPDATE trips SET version=version+1 WHERE id=?",trip);
        assertThrows(RouteChangedException.class,() -> service.confirm(owner,trip,preview.previewId(),request,key()));
        assertEquals(0,partialUsed(owner,"DAY","PARTIAL_REBUILD"));
    }

    @Test
    void failedWeatherCheckRetainsAttemptAndRejectsNewKeyDuringCooldown() {
        long owner=user(),trip=trip(owner);
        weatherTrip(owner,trip);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new ru.shturmanai.exception.ExternalServiceException("TEST_WEATHER_FAILURE"));
        var service=weatherRebuild(weather,catalog);
        var request=new ru.shturmanai.dto.request.WeatherRebuildRequest(routeVersion(trip));
        String firstKey=key();
        assertThrows(ru.shturmanai.exception.ExternalServiceException.class,() -> service.preview(owner,trip,request,firstKey));
        assertThrows(IdempotencyException.class,() -> service.preview(owner,trip,request,firstKey));
        assertThrows(ru.shturmanai.exception.ConflictException.class,() -> service.preview(owner,trip,request,key()));
        assertEquals("FAILED",jdbc.queryForObject("SELECT state FROM weather_rebuild_previews WHERE trip_id=?",String.class,trip));
        assertEquals(1,counter(owner,"WEATHER_ADVICE"));
        org.mockito.Mockito.verifyNoInteractions(catalog);
        org.mockito.Mockito.verify(weather,org.mockito.Mockito.times(1)).getLocalForecast(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void concurrentWeatherPreviewKeysDoNotDuplicateProviderRequest() throws Exception {
        long owner=user(),trip=trip(owner);
        weatherTrip(owner,trip);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        var started=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString())).thenAnswer(invocation -> {
            started.countDown();
            if (!release.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            return null;
        });
        var service=weatherRebuild(weather,catalog);
        var request=new ru.shturmanai.dto.request.WeatherRebuildRequest(routeVersion(trip));
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=executor.submit(() -> service.preview(owner,trip,request,key()));
            try {
                assertTrue(started.await(10,TimeUnit.SECONDS));
                assertThrows(ru.shturmanai.exception.ConflictException.class,() -> service.preview(owner,trip,request,key()));
            } finally { release.countDown(); }
            assertFalse(a.get(10,TimeUnit.SECONDS).forecastAvailable());
        }
        assertEquals(1,counter(owner,"WEATHER_ADVICE"));
        org.mockito.Mockito.verify(weather,org.mockito.Mockito.times(1)).getLocalForecast(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verifyNoInteractions(catalog);
    }

    @Test
    void queuedWeatherApprovalWithIncompatibleSecondChangeRollsBackFirstChange() {
        long owner=user(),trip=trip(owner);
        var date=LocalDate.now(java.time.ZoneId.of("Europe/Moscow")).plusDays(1);
        jdbc.update("UPDATE trips SET start_date=?,end_date=? WHERE id=?",date,date.plusDays(1),trip);
        applyCatalogJob(owner,enqueue(owner,trip,key()),List.of(weatherPlace("a-park","Парки",null),weatherPlace("b-park","Парки",null)));
        var days=dayIds(trip);
        long first=pointsOfDay(days.getFirst()).getFirst(), second=pointsOfDay(days.getLast()).getFirst();
        String oldFirst=pointSnapshot(first),oldSecond=pointSnapshot(second);
        long version=routeVersion(trip);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        var ai=org.mockito.Mockito.mock(ru.shturmanai.ai.AiClient.class);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(rainyForecast(date));
        var allHours=new ru.shturmanai.integration.catalog.CatalogOpeningHours(Map.of(),Map.of(
                date,List.of(new ru.shturmanai.integration.catalog.CatalogOpeningHours.Interval(0,1440)),
                date.plusDays(1),List.of(new ru.shturmanai.integration.catalog.CatalogOpeningHours.Interval(0,1440))),null,null);
        org.mockito.Mockito.when(catalog.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(weatherPlace("library1","Библиотеки",allHours),weatherPlace("library2","Библиотеки",allHours)));
        var service=weatherRebuild(weather,catalog);
        var request=new ru.shturmanai.dto.request.WeatherRebuildRequest(version);
        var preview=service.preview(owner,trip,request,key());
        assertEquals(2,preview.alternatives().size());
        var job=service.confirm(owner,trip,preview.previewId(),request,key());
        var json=app.getBean(tools.jackson.databind.json.JsonMapper.class);
        var stored=json.readValue(jobs.getOwned(owner,job.jobId()).getRequestPayload(),ru.shturmanai.ai.RouteGenerationRequest.class);
        var approved=stored.partial().approvedWeather();
        var replacements=new ArrayList<>(approved.replacements());
        var last=replacements.getLast();
        // Имитируем несовместимость последнего интервала сохранённого снимка.
        replacements.set(replacements.size()-1,new ru.shturmanai.ai.ApprovedWeatherRebuild.Replacement(
                last.dayId(),last.pointId(),last.previousDgisId(),last.place(),last.start(),last.end().plusMinutes(1)));
        var invalid=new ru.shturmanai.ai.ApprovedWeatherRebuild(approved.previewId(),approved.expiresAt(),replacements);
        jdbc.update("UPDATE ai_generation_jobs SET request_payload=? WHERE id=?",json.writeValueAsString(stored.withPartial(
                new ru.shturmanai.ai.RouteGenerationRequest.PartialScope(stored.partial().dayIds(),invalid))),job.jobId());
        org.mockito.Mockito.clearInvocations(weather,catalog);
        new ru.shturmanai.ai.AiJobRunner(jobs,app.getBean(ItineraryApplyService.class),ai,weather,catalog,
                app.getBean(ru.shturmanai.ai.ServerRulesRouteBuilder.class),app.getBean(ru.shturmanai.service.SwitchService.class),
                true,json,25,travelerProfiles(),app.getBean(ru.shturmanai.service.GroupInterestService.class)).runNext();
        org.mockito.Mockito.verifyNoInteractions(weather,catalog,ai);
        assertEquals(AiJobStatus.FAILED,jobs.getOwned(owner,job.jobId()).getStatus());
        assertEquals(oldFirst,pointSnapshot(first));
        assertEquals(oldSecond,pointSnapshot(second));
        assertEquals(version,routeVersion(trip));
    }

    private void monitorSetting(String key,String value) {
        jdbc.update("""
                INSERT INTO app_settings(key,value,value_type,version,updated_at)
                VALUES (?,?,'STRING',1,NOW()) ON CONFLICT(key) DO UPDATE SET value=excluded.value
                ""","app.weather.monitor-"+key,value);
    }

    private ru.shturmanai.service.WeatherMonitorStore monitorStore() {
        return app.getBean(ru.shturmanai.service.WeatherMonitorStore.class);
    }

    private ru.shturmanai.service.WeatherMonitorService monitor(ru.shturmanai.integration.weather.WeatherClient weather) {
        configureBudget(1000,1000);
        monitorSetting("enabled","true");
        return new ru.shturmanai.service.WeatherMonitorService(monitorStore(),weather,
                app.getBean(ru.shturmanai.service.SettingsService.class),app.getBean(ru.shturmanai.service.SwitchService.class),
                app.getBean(ru.shturmanai.service.auth.AccountRiskService.class),
                app.getBean(ru.shturmanai.service.provider.ProviderBudgetPolicy.class));
    }

    private ru.shturmanai.integration.weather.WeatherClient weatherMock(LocalDate date) {
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(rainyForecast(date));
        return weather;
    }

    private void forceMonitorDue(long trip) {
        // Пропускаем часы без sleeps и соблюдаем V26 CHECK constraints.
        jdbc.update("""
                UPDATE weather_monitors SET last_attempt_at=now()-interval '7 hours',
                  lease_until=now()-interval '7 hours',
                  next_check_at=now()-interval '1 minute'
                WHERE trip_id=?
                """,trip);
    }

    private java.time.Instant monitorDue(long trip) {
        return jdbc.queryForObject("SELECT next_check_at FROM weather_monitors WHERE trip_id=?",
                (rs,n)->rs.getObject(1,java.time.OffsetDateTime.class).toInstant(),trip);
    }

    @Test
    void monitorBeforeTripChecksOnceThenSchedulesArrivalAndNeverChangesRoute() {
        long owner=user(), trip=trip(owner);
        var date=weatherTrip(owner,trip);
        jdbc.update("UPDATE trips SET arrival_time=TIME '12:00' WHERE id=?",trip);
        long version=routeVersion(trip);
        long park=pointId(trip,"a-park");
        String before=pointSnapshot(park);
        var weather=weatherMock(date);
        var service=monitor(weather);
        assertTrue(service.runOne());
        assertFalse(service.runOne());
        assertEquals(date.atTime(12,0).atZone(java.time.ZoneId.of("Europe/Moscow")).toInstant(),monitorDue(trip));
        var state=monitorStore().find(owner,trip);
        assertEquals("READY",state.state());
        assertNotNull(state.notification());
        assertFalse(state.notification().stale());
        assertEquals(park,state.notification().risks().getFirst().pointId());
        assertEquals(version,routeVersion(trip));
        assertEquals(before,pointSnapshot(park));
        assertEquals(0,counter(owner,"WEATHER_ADVICE"));
        assertEquals(1,counter(owner,"WEATHER_MONITOR"));
        assertEquals(0,partialUsed(owner,"DAY","PARTIAL_REBUILD"));
        org.mockito.Mockito.verify(weather).getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("Europe/Moscow"));
        long stranger=user();
        assertEquals(1,monitorStore().inbox(owner,true,50).size());
        assertTrue(monitorStore().inbox(stranger,false,50).isEmpty());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->monitorStore().find(stranger,trip));
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->monitorStore().read(stranger,trip,state.notification().id()));
        monitorStore().read(owner,trip,state.notification().id());
        var read=monitorStore().find(owner,trip).notification().readAt();
        assertNotNull(read);
        assertTrue(monitorStore().inbox(owner,true,50).isEmpty());
        assertEquals(1,monitorStore().inbox(owner,false,50).size());
        monitorStore().read(owner,trip,state.notification().id());
        assertEquals(read,monitorStore().find(owner,trip).notification().readAt());
    }

    @Test
    void monitorDuringTripRefreshesAndDeduplicatesReadNotificationUntilRiskChanges() {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        jdbc.update("UPDATE trips SET status='ACTIVE', start_date=? WHERE id=?",date.minusDays(1),trip);
        var weather=weatherMock(date);
        var service=monitor(weather);
        assertTrue(service.runOne());
        var first=monitorStore().find(owner,trip).notification();
        assertNotNull(first);
        var duration=java.time.Duration.between(java.time.Instant.now(),monitorDue(trip)).toMinutes();
        assertTrue(duration>=358 && duration<=360);
        monitorStore().read(owner,trip,first.id());
        forceMonitorDue(trip);
        assertTrue(service.runOne());
        var same=monitorStore().find(owner,trip).notification();
        assertEquals(first.id(),same.id());
        assertNotNull(same.readAt());

        var windy=rainyForecast(date);
        var hours=windy.hours().stream().map(h->new ru.shturmanai.integration.weather.WeatherForecast.HourForecast(
                h.time(),h.temperature(),java.math.BigDecimal.ZERO,0,java.math.BigDecimal.valueOf(50),0)).toList();
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(new ru.shturmanai.integration.weather.WeatherForecast("Open-Meteo",date,date.plusDays(1),List.of(),"Europe/Moscow",hours));
        forceMonitorDue(trip);
        assertTrue(service.runOne());
        var changed=monitorStore().find(owner,trip).notification();
        assertNotEquals(first.id(),changed.id());
        assertNull(changed.readAt());
        assertEquals(List.of("WIND"),changed.risks().getFirst().reasons());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->monitorStore().read(owner,trip,first.id()));

        var dry=hours.stream().map(h->new ru.shturmanai.integration.weather.WeatherForecast.HourForecast(
                h.time(),h.temperature(),h.precipitation(),h.precipitationProb(),java.math.BigDecimal.TEN,0)).toList();
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(new ru.shturmanai.integration.weather.WeatherForecast("Open-Meteo",date,date.plusDays(1),List.of(),"Europe/Moscow",dry));
        forceMonitorDue(trip);
        assertTrue(service.runOne());
        assertNull(monitorStore().find(owner,trip).notification());
        assertEquals(4,counter(owner,"WEATHER_MONITOR"));
    }

    @Test
    void monitorUnavailableForecastPreservesPreviousWarningButMarksItStale() {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        var weather=weatherMock(date);
        var service=monitor(weather);
        assertTrue(service.runOne());
        var first=monitorStore().find(owner,trip).notification();
        assertNotNull(first);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(null);
        forceMonitorDue(trip);
        assertTrue(service.runOne());
        var state=monitorStore().find(owner,trip);
        assertEquals("UNAVAILABLE",state.state());
        assertEquals(first.id(),state.notification().id());
        assertTrue(state.notification().stale());
        assertEquals(0,counter(owner,"WEATHER_ADVICE"));
    }

    @Test
    void monitorSkipsFarFutureEndedDraftAndDisabledAccounts() {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        var weather=weatherMock(date);
        var service=monitor(weather);
        jdbc.update("UPDATE trips SET arrival_time=TIME '00:00',start_date=?,end_date=? WHERE id=?",
                date.plusDays(3),date.plusDays(4),trip);
        assertFalse(service.runOne());
        jdbc.update("UPDATE trips SET start_date=?,end_date=? WHERE id=?",date.minusDays(3),date.minusDays(2),trip);
        assertFalse(service.runOne());
        jdbc.update("UPDATE trips SET start_date=?,end_date=?,status='DRAFT' WHERE id=?",date,date.plusDays(1),trip);
        assertFalse(service.runOne());
        jdbc.update("UPDATE trips SET status='READY' WHERE id=?",trip);
        jdbc.update("UPDATE users SET email_verified_at=NULL WHERE id=?",owner);
        assertFalse(service.runOne());
        jdbc.update("UPDATE users SET email_verified_at=clock_timestamp() AT TIME ZONE 'UTC' WHERE id=?",owner);
        monitorSetting("enabled","false");
        assertFalse(service.runOne());
        monitorSetting("enabled","true");
        budgetSetting("operation.weather.approved","false");
        assertFalse(service.runOne());
        org.mockito.Mockito.verifyNoInteractions(weather);
        assertEquals(0,counter(owner,"WEATHER_MONITOR"));
    }

    @Test
    void parallelMonitorsAndManualPreviewShareDurableClaimAndForecast() throws Exception {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var started=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(i->{
                    assertEquals(owner,ProviderCallContext.capture().userId());
                    started.countDown();
                    if (!release.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                    return rainyForecast(date);
                });
        var service=monitor(weather);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        org.mockito.Mockito.when(catalog.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(indoorWeatherAlternative(date)));
        var manual=weatherRebuild(weather,catalog);
        var request=new ru.shturmanai.dto.request.WeatherRebuildRequest(routeVersion(trip));
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=executor.submit(service::runOne);
            try {
                assertTrue(started.await(10,TimeUnit.SECONDS));
                assertFalse(service.runOne());
                assertThrows(ru.shturmanai.exception.ConflictException.class,()->manual.preview(owner,trip,request,key()));
                assertEquals(0,counter(owner,"WEATHER_ADVICE"));
                org.mockito.Mockito.verifyNoInteractions(catalog);
            } finally { release.countDown(); }
            assertTrue(a.get(10,TimeUnit.SECONDS));
        }
        var preview=manual.preview(owner,trip,request,key());
        assertTrue(preview.forecastAvailable());
        assertEquals(1,preview.alternatives().size());
        assertEquals(1,counter(owner,"WEATHER_MONITOR"));
        assertEquals(1,counter(owner,"WEATHER_ADVICE"));
        org.mockito.Mockito.verify(weather,org.mockito.Mockito.times(1)).getLocalForecast(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void monitorReusesManualSnapshotWithoutSecondHttpOrAutomaticQuota() {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        var weather=weatherMock(date);
        var catalog=org.mockito.Mockito.mock(ru.shturmanai.integration.catalog.DgisCatalogClient.class);
        org.mockito.Mockito.when(catalog.search(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(indoorWeatherAlternative(date)));
        var manual=weatherRebuild(weather,catalog);
        var preview=manual.preview(owner,trip,new ru.shturmanai.dto.request.WeatherRebuildRequest(routeVersion(trip)),key());
        assertTrue(preview.forecastAvailable());
        var service=monitor(weather);
        assertTrue(service.runOne());
        assertNotNull(monitorStore().find(owner,trip).notification());
        assertEquals(0,counter(owner,"WEATHER_MONITOR"));
        assertEquals(1,counter(owner,"WEATHER_ADVICE"));
        org.mockito.Mockito.verify(weather,org.mockito.Mockito.times(1)).getLocalForecast(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void monitorDiscardsResultWhenRouteVersionChangesDuringExternalRequest() {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        long version=routeVersion(trip);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(i->{jdbc.update("UPDATE trips SET version=version+1 WHERE id=?",trip);return rainyForecast(date);});
        var service=monitor(weather);
        assertTrue(service.runOne());
        assertEquals(version+1,routeVersion(trip));
        assertEquals("STALE",monitorStore().find(owner,trip).state());
        assertNull(monitorStore().find(owner,trip).notification());
        assertNull(jdbc.queryForObject("SELECT forecast_payload FROM weather_monitors WHERE trip_id=?",String.class,trip));
        assertFalse(service.runOne());
        assertEquals(1,counter(owner,"WEATHER_MONITOR"));
    }

    @Test
    void monitorRecoversAbandonedClaimOnlyAtDueTimeAndDoesNotUseStaleAlert() {
        long owner=user(),trip=trip(owner);
        var date=weatherTrip(owner,trip);
        jdbc.update("""
                INSERT INTO weather_monitors(trip_id,claim_id,claim_version,state,last_attempt_at,lease_until,next_check_at)
                VALUES (?,?,?,'RUNNING',NOW()-interval '20 minutes',NOW()-interval '10 minutes',NOW()+interval '5 hours')
                """,trip,UUID.randomUUID(),routeVersion(trip));
        var weather=weatherMock(date);
        var service=monitor(weather);
        assertFalse(service.runOne());
        assertEquals("FAILED",monitorStore().find(owner,trip).state());
        forceMonitorDue(trip);
        assertTrue(service.runOne());
        assertEquals("READY",monitorStore().find(owner,trip).state());
        assertEquals(1,counter(owner,"WEATHER_MONITOR"));
        org.mockito.Mockito.verify(weather).getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void monitorProviderGateAndDailyCapPreventPhysicalRetriesAndDoNotSpendUserAdviceQuota() {
        long owner=user(),trip=trip(owner),second=trip(owner);
        var date=weatherTrip(owner,trip);
        weatherTrip(owner,second);
        var weather=org.mockito.Mockito.mock(ru.shturmanai.integration.weather.WeatherClient.class);
        var physical=new AtomicInteger();
        org.mockito.Mockito.when(weather.getLocalForecast(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(i->gate().execute(ProviderOperation.WEATHER_FORECAST,()->{
                    physical.incrementAndGet();
                    return rainyForecast(date);
                }));
        var service=monitor(weather);
        monitorSetting("user-checks-per-day","1");
        budgetSetting("operation.weather.day.requests","1");
        // Существующий физический запрос уже занял единственное место бюджета.
        new ProviderCallContext(owner,null).call(()->gate().execute(ProviderOperation.WEATHER_FORECAST,()->"ok"));
        assertFalse(service.runOne()); // бюджет отказал до supplier
        assertEquals(0,physical.get());
        assertEquals(1,callCount());
        assertFalse(service.runOne()); // другая поездка не получит вторую принятую фоновую попытку
        assertEquals(1,counter(owner,"WEATHER_MONITOR"));
        assertEquals(0,counter(owner,"WEATHER_ADVICE"));
        assertEquals("FAILED",jdbc.queryForObject("SELECT state FROM weather_monitors WHERE trip_id=?",String.class,trip));
        assertEquals("LIMIT",jdbc.queryForObject("SELECT state FROM weather_monitors WHERE trip_id=?",String.class,second));
        assertFalse(service.runOne());
    }

    @Test
    void versionMismatchAndRunningDeletionRefundExactlyOnceWithoutRefundingAttempts() {
        long owner = user(), trip = trip(owner);
        var job = enqueue(owner, trip, key());
        jobs.claimNext().orElseThrow();
        jdbc.update("UPDATE trips SET version=version+1 WHERE id=?", trip);
        app.getBean(ItineraryApplyService.class).apply(job.jobId(), "{}", SelectionMode.AI, null, prepared(false));
        assertEquals(AiJobStatus.FAILED, jobs.getOwned(owner, job.jobId()).getStatus());
        assertEquals(0, quota(owner));
        var second = enqueue(owner, trip, key());
        assertEquals(second.jobId(), jobs.claimNext().orElseThrow().id());
        jdbc.update("DELETE FROM trips WHERE id=?", trip);
        assertEquals(0, quota(owner));
        assertEquals(2, attempts(owner));
        assertEquals(0, results(owner));
    }

    @Test
    void refundChangesOriginalUtcDayAndKeepsProviderCharges() {
        configureBudget(1000, 1000);
        long owner = user(), trip = trip(owner);
        var job = enqueue(owner, trip, key());
        jobs.claimNext().orElseThrow();
        new ProviderCallContext(owner, job.jobId()).run(() ->
                gate().execute(ProviderOperation.DGIS_PLACES, () -> "ok"));
        jdbc.update("UPDATE usage_counters SET period_start=period_start-1 WHERE subject_id=? AND metric IN ('FULL_GENERATION','FULL_GENERATION_ATTEMPTS')", owner);
        jdbc.update("UPDATE ai_generation_jobs SET reserved_quota_day=reserved_quota_day-1 WHERE id=?", job.jobId());
        jobs.fail(job.jobId(), "TEST");
        assertEquals(0, quota(owner));
        assertEquals(1, attempts(owner));
        assertEquals(1, callCount());
    }

    private String email(long id) {
        return jdbc.queryForObject("SELECT email FROM users WHERE id=?", String.class, id);
    }
    private long account() {
        long id = user();
        jdbc.update("UPDATE users SET password_hash=? WHERE id=?",
                app.getBean(PasswordEncoder.class).encode("OldPass123"), id);
        return id;
    }

    private boolean acceptedAccess(String raw) throws Exception {
        var filter = new JwtAuthenticationFilter(app.getBean(JwtService.class),
                app.getBean(UserRepository.class), app.getBean(RefreshTokenRepository.class));
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + raw);
        SecurityContextHolder.clearContext();
        try {
            filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
            return SecurityContextHolder.getContext().getAuthentication() != null;
        } finally { SecurityContextHolder.clearContext(); }
    }

    @Test
    void accountErasureRequiresConfirmationAndPasswordAndInvalidatesSessions() throws Exception {
        long owner=account(), member=account(), owned=trip(owner), other=trip(member);
        var auth=app.getBean(AuthService.class);
        var login=auth.login(new LoginRequest(email(owner),"OldPass123"));
        var second=auth.login(new LoginRequest(email(owner),"OldPass123"));
        var actor=app.getBean(JwtService.class).parseAccessToken(login.accessToken()).orElseThrow();
        var service=app.getBean(ru.shturmanai.service.AccountErasureService.class);
        var access=app.getBean(ru.shturmanai.service.TripAccessService.class);
        access.acceptInvitation(member,access.createInvitation(owner,owned).token());
        access.acceptInvitation(owner,access.createInvitation(member,other).token());
        assertEquals(1,service.preview(actor).ownedTrips());
        assertEquals(1,service.preview(actor).sharedOwnedTrips());
        assertEquals(1,service.preview(actor).otherTrips());
        assertThrows(ru.shturmanai.exception.BadRequestException.class,
                ()->service.erase(actor,"OldPass123",false,true));
        assertThrows(ru.shturmanai.exception.BadRequestException.class,
                ()->service.erase(actor,"wrong",true,true));
        assertTrue(acceptedAccess(login.accessToken()));
        jdbc.update("""
                INSERT INTO expenses(trip_id,category,amount,note,created_by,created_at,updated_at)
                VALUES(?,'FOOD',123,'private note',?,NOW(),NOW())
                """,other,owner);
        jdbc.update("""
                INSERT INTO chat_messages(trip_id,user_id,sender_type,content,created_at)
                VALUES(?,?,'USER','private message',NOW()),(?,NULL,'AI','derived message',NOW()),
                (?,?,'USER','other member message',NOW())
                """,other,owner,other,other,member);
        configureBudget(1000,1000);
        new ProviderCallContext(owner,null).run(()->gate().execute(ProviderOperation.DGIS_PLACES,()->"ok"));
        long charge=jdbc.queryForObject("SELECT sum(accounted_kopecks) FROM provider_usage",Long.class);
        service.erase(actor,"OldPass123",true,true);
        assertFalse(acceptedAccess(login.accessToken()));
        assertFalse(acceptedAccess(second.accessToken()));
        assertThrows(UnauthorizedException.class,()->auth.refresh(login.refreshToken()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?",Integer.class,owner));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM trips WHERE id=?",Integer.class,owned));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM trips WHERE id=?",Integer.class,other));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM trip_members WHERE user_id=?",Integer.class,owner));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM expenses WHERE trip_id=? AND amount=123 AND created_by IS NULL AND note IS NULL",Integer.class,other));
        assertEquals(List.of("other member message"),jdbc.queryForList("SELECT content FROM chat_messages WHERE trip_id=?",String.class,other));
        assertEquals(charge,jdbc.queryForObject("SELECT sum(accounted_kopecks) FROM provider_usage WHERE user_id=0",Long.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM account_deletion_journal WHERE account_id=?",Integer.class,owner));
    }

    @Test
    void erasureReplayUsesStableIdentityAndIsIdempotent() {
        long account=user();
        UUID identity=jdbc.queryForObject("SELECT account_identity FROM users WHERE id=?",UUID.class,account);
        UUID event=UUID.randomUUID();
        var time=java.time.OffsetDateTime.parse("2026-12-26T12:00:00Z");
        assertTrue(jdbc.queryForObject("SELECT erase_account(?,?,?,?,true)",Boolean.class,identity,account,event,time));
        assertFalse(jdbc.queryForObject("SELECT erase_account(?,?,?,?,true)",Boolean.class,identity,account,event,time));
        jdbc.update("INSERT INTO users(id,email,password_hash,full_name,created_at,updated_at) VALUES(?,'distinct@test.example','hash','Other',NOW(),NOW())",account);
        assertFalse(jdbc.queryForObject("SELECT erase_account(?,?,?,?,true)",Boolean.class,identity,account,event,time));
        assertEquals("distinct@test.example",jdbc.queryForObject("SELECT email FROM users WHERE id=?",String.class,account));
        assertFalse(jdbc.queryForObject("SELECT erase_account(?,?,?,?,true)",Boolean.class,UUID.randomUUID(),account,UUID.randomUUID(),time));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?",Integer.class,account));
    }

    @Test
    void accountErasureQueuesPdfDeletionAndRetriesAfterPendingExport() throws Exception {
        long owner=account(), owned=trip(owner);
        var login=app.getBean(AuthService.class).login(new LoginRequest(email(owner),"OldPass123"));
        var actor=app.getBean(JwtService.class).parseAccessToken(login.accessToken()).orElseThrow();
        var service=app.getBean(ru.shturmanai.service.AccountErasureService.class);
        var file=app.getBean(ru.shturmanai.service.ExportStore.class).createPending(owner,owned);
        assertThrows(ru.shturmanai.exception.ConflictException.class,
                ()->service.erase(actor,"OldPass123",true,true));
        assertTrue(acceptedAccess(login.accessToken()));
        Path path=exports.resolve("export_"+owned+"_"+file.getId()+".pdf");
        Files.writeString(path,"test pdf");
        try {
            app.getBean(ru.shturmanai.service.ExportStore.class).markReady(file.getId(),path.toString());
            service.erase(actor,"OldPass123",true,true);
            app.getBean(ru.shturmanai.service.AccountErasureFileCleanup.class).cleanup();
            assertFalse(Files.exists(path));
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM account_erasure_files",Integer.class));
        } finally { Files.deleteIfExists(path); }
    }

    @Test
    void accountErasureHttpRequiresBearerAndClearsRefreshCookie() throws Exception {
        long owner=account();
        var login=app.getBean(AuthService.class).login(new LoginRequest(email(owner),"OldPass123"));
        try(var client=HttpClient.newHttpClient()) {
            String path="/api/v1/users/me";
            assertEquals(401,http(client,"GET",path+"/deletion-preview",null,null,null,null).statusCode());
            assertEquals(200,http(client,"GET",path+"/deletion-preview",null,null,null,login.accessToken()).statusCode());
            String body="{\"currentPassword\":\"OldPass123\",\"confirm\":true,\"deleteOwnedTrips\":true}";
            var response=http(client,"POST",path+"/deletion",body,null,null,login.accessToken());
            assertEquals(204,response.statusCode());
            assertTrue(response.headers().allValues("Set-Cookie").stream()
                    .anyMatch(value->value.contains("shturman-dev-refresh=")&&value.contains("Max-Age=0")));
            assertEquals(401,http(client,"GET",path,null,null,null,login.accessToken()).statusCode());
        }
    }

    @Test
    void replayRevokesOnlyItsFamilyAndLogoutAllRevokesEverySession() throws Exception {
        long owner = account();
        var auth = app.getBean(AuthService.class);
        var request = new LoginRequest(email(owner), "OldPass123");
        var first = auth.login(request);
        var independent = auth.login(request);
        assertTrue(acceptedAccess(first.accessToken()));
        var changed = auth.refresh(first.refreshToken());
        assertTrue(acceptedAccess(changed.accessToken()));
        assertThrows(UnauthorizedException.class, () -> auth.refresh(first.refreshToken()));
        assertFalse(acceptedAccess(changed.accessToken()));
        assertThrows(UnauthorizedException.class, () -> auth.refresh(changed.refreshToken()));
        assertTrue(acceptedAccess(independent.accessToken()));
        var rotated = auth.refresh(independent.refreshToken());
        auth.logoutAll(owner);
        assertFalse(acceptedAccess(rotated.accessToken()));
        assertThrows(UnauthorizedException.class, () -> auth.refresh(rotated.refreshToken()));
    }

    @Test
    void concurrentRefreshCannotLeaveAValidFamilyAfterReplay() throws Exception {
        long owner = account();
        var auth = app.getBean(AuthService.class);
        var initial = auth.login(new LoginRequest(email(owner), "OldPass123"));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> attempt = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { auth.refresh(initial.refreshToken()); return true; }
                catch (UnauthorizedException e) { return false; }
            };
            var a = pool.submit(attempt); var b = pool.submit(attempt);
            assertNotEquals(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*)::int FROM refresh_tokens WHERE user_id=? AND revoked=false", Integer.class, owner));
        assertFalse(acceptedAccess(initial.accessToken()));
    }

    @Test
    void resetUsesVerifiedEmailOneTimeHashAndInvalidatesPreviousAccessAndRefresh() throws Exception {
        authSetting("app.auth.mail.day-limit", "10");
        authSetting("app.auth.mail.month-limit", "10");
        var received = new AtomicReference<String>();
        var deliveries = new AtomicInteger();
        var service = new PasswordResetService(app.getBean(PasswordResetStore.class), fakeCaptcha(new AtomicInteger()),
                new VerificationMailSender() {
                    @Override public boolean ready() { return true; }
                    @Override public void send(String email, String raw) { fail("unexpected"); }
                    @Override public void sendPasswordReset(String email, String link) {
                        received.set(link); deliveries.incrementAndGet();
                    }
                }, authLimits(), Runnable::run, "https://example.test");
        long owner = account(), unverified = account();
        unverify(unverified);
        var auth = app.getBean(AuthService.class);
        var old = auth.login(new LoginRequest(email(owner), "OldPass123"));
        assertTrue(service.ready());
        service.request("unknown@test.example", "captcha-unknown", "192.0.2.1");
        service.request(email(unverified), "captcha-unverified", "192.0.2.1");
        assertEquals(0, deliveries.get());
        service.request(email(owner), "captcha-real", "192.0.2.1");
        assertEquals(1, deliveries.get());
        String prefix = "https://example.test/#/reset-password?token=";
        assertTrue(received.get().startsWith(prefix));
        String raw = received.get().substring(prefix.length());
        assertEquals(ru.shturmanai.service.auth.AuthHashes.token(raw),
                jdbc.queryForObject("SELECT token_hash FROM password_resets WHERE user_id=?", String.class, owner));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*)::int FROM auth_attempts WHERE metric='MAIL_GLOBAL_DAY'", Integer.class));
        service.confirm(raw, "NewPass123", "192.0.2.1");
        assertThrows(BadRequestException.class, () -> service.confirm(raw, "OtherPass123", "192.0.2.1"));
        assertThrows(UnauthorizedException.class, () -> auth.login(new LoginRequest(email(owner), "OldPass123")));
        assertThrows(UnauthorizedException.class, () -> auth.refresh(old.refreshToken()));
        assertFalse(acceptedAccess(old.accessToken()));
        assertTrue(acceptedAccess(auth.login(new LoginRequest(email(owner), "NewPass123")).accessToken()));
    }

    @Test
    void expiredResetCannotChangePasswordAndConcurrentConfirmConsumesExactlyOnce() throws Exception {
        authSetting("app.auth.mail.day-limit", "10");
        authSetting("app.auth.mail.month-limit", "10");
        var captcha = fakeCaptcha(new AtomicInteger());
        var store = app.getBean(PasswordResetStore.class);
        long owner = account();
        String email = email(owner), ip = "192.0.2.1";
        var action = ru.shturmanai.service.auth.CaptchaAction.PASSWORD_RESET;
        captcha.verify(action, "reset-expiry", ip);
        var expired = store.prepare(email, "reset-expiry", ip);
        jdbc.update("UPDATE password_resets SET expires_at=clock_timestamp()-interval '1 second' WHERE user_id=?", owner);
        assertThrows(BadRequestException.class, () -> store.confirm(expired.token(), "OtherPass123"));
        jdbc.update("UPDATE auth_attempts SET created_at=clock_timestamp()-interval '2 minutes' WHERE metric='MAIL_EMAIL_COOLDOWN'");
        captcha.verify(action, "reset-concurrent", ip);
        var valid = store.prepare(email, "reset-concurrent", ip);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> attempt = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { store.confirm(valid.token(), "NewPass123"); return true; }
                catch (BadRequestException e) { return false; }
            };
            var a = pool.submit(attempt); var b = pool.submit(attempt);
            assertNotEquals(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
        assertEquals(1L, jdbc.queryForObject("SELECT auth_version FROM users WHERE id=?", Long.class, owner));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*)::int FROM password_resets", Integer.class));
    }

    private record Csrf(String cookie, String token) {}

    private HttpResponse<String> http(HttpClient client, String method, String path, String body,
                                      String cookie, String csrf, String access) throws Exception {
        String base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
        var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(15))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) builder.header("Content-Type", "application/json");
        if (cookie != null) builder.header("Cookie", cookie);
        if (csrf != null) builder.header("X-CSRF-TOKEN", csrf);
        if (access != null) builder.header("Authorization", "Bearer " + access);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private tools.jackson.databind.JsonNode json(String body) {
        return app.getBean(tools.jackson.databind.json.JsonMapper.class).readTree(body);
    }

    private String cookieHeader(HttpResponse<String> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(v -> v.startsWith(name + "=")).findFirst().orElseThrow();
    }

    private String pair(String header) { return header.split(";", 2)[0]; }

    private Csrf csrf(HttpClient client) throws Exception {
        var response = http(client, "GET", "/api/v1/auth/csrf", null, null, null, null);
        assertEquals(200, response.statusCode(), response.body());
        String cookie = cookieHeader(response, "shturman-dev-csrf");
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("SameSite=Strict"));
        assertEquals("X-CSRF-TOKEN", json(response.body()).path("headerName").asString());
        String token = json(response.body()).path("token").asString();
        assertFalse(token.isBlank());
        return new Csrf(pair(cookie), token);
    }

    @Test
    void cookieAuthRequiresCsrfRotatesAndNeverReturnsRefreshInJson() throws Exception {
        long owner = account();
        String login = app.getBean(tools.jackson.databind.json.JsonMapper.class)
                .writeValueAsString(new LoginRequest(email(owner), "OldPass123"));
        try (var client = HttpClient.newHttpClient()) {
            var csrf = csrf(client);
            assertEquals(403, http(client, "POST", "/api/v1/auth/login", login, null, null, null).statusCode());
            assertEquals(403, http(client, "POST", "/api/v1/auth/login", login, csrf.cookie(), null, null).statusCode());
            assertEquals(403, http(client, "POST", "/api/v1/auth/login", login, csrf.cookie(), "wrong", null).statusCode());
            var logged = http(client, "POST", "/api/v1/auth/login", login, csrf.cookie(), csrf.token(), null);
            assertEquals(200, logged.statusCode(), logged.body());
            assertFalse(json(logged.body()).has("refreshToken"));
            String firstAccess = json(logged.body()).path("accessToken").asString();
            String set = cookieHeader(logged, "shturman-dev-refresh");
            assertTrue(set.contains("HttpOnly") && set.contains("SameSite=Strict") && set.contains("Max-Age="), set);
            String first = pair(set);
            String both = csrf.cookie() + "; " + first;
            assertEquals(401, http(client, "GET", "/api/v1/users/me", null, both, null, null).statusCode());
            assertEquals(200, http(client, "GET", "/api/v1/users/me", null, null, null, firstAccess).statusCode());
            assertEquals(403, http(client, "POST", "/api/v1/auth/refresh", null, both, null, null).statusCode());
            assertEquals(403, http(client, "POST", "/api/v1/auth/logout", null, both, null, null).statusCode());
            String bodyToken = first.substring(first.indexOf('=') + 1);
            assertEquals(401, http(client, "POST", "/api/v1/auth/refresh",
                    "{\"refreshToken\":\"" + bodyToken + "\"}", csrf.cookie(), csrf.token(), null).statusCode());
            var rotated = http(client, "POST", "/api/v1/auth/refresh", null, both, csrf.token(), null);
            assertEquals(200, rotated.statusCode(), rotated.body());
            String second = pair(cookieHeader(rotated, "shturman-dev-refresh"));
            assertNotEquals(first, second);
            assertFalse(json(rotated.body()).has("refreshToken"));
            String secondAccess = json(rotated.body()).path("accessToken").asString();
            var replay = http(client, "POST", "/api/v1/auth/refresh", null, both, csrf.token(), null);
            assertEquals(401, replay.statusCode(), replay.body());
            assertTrue(cookieHeader(replay, "shturman-dev-refresh").contains("Max-Age=0"));
            assertEquals(401, http(client, "GET", "/api/v1/users/me", null, null, null, secondAccess).statusCode());
            assertEquals(401, http(client, "POST", "/api/v1/auth/refresh", null, csrf.cookie() + "; " + second, csrf.token(), null).statusCode());
            var again = http(client, "POST", "/api/v1/auth/login", login, csrf.cookie(), csrf.token(), null);
            assertEquals(200, again.statusCode());
            String active = pair(cookieHeader(again, "shturman-dev-refresh"));
            var logout = http(client, "POST", "/api/v1/auth/logout", null, csrf.cookie() + "; " + active, csrf.token(), null);
            assertEquals(204, logout.statusCode());
            assertTrue(cookieHeader(logout, "shturman-dev-refresh").contains("Max-Age=0"));
            assertEquals(401, http(client, "GET", "/api/v1/users/me", null, null, null,
                    json(again.body()).path("accessToken").asString()).statusCode());
        }
    }

    @Test
    void sessionListIsScopedAndRevocationCannotAffectOtherAccount() throws Exception {
        long owner = account(), stranger = account();
        var auth = app.getBean(AuthService.class);
        var one = auth.login(new LoginRequest(email(owner), "OldPass123"));
        var two = auth.login(new LoginRequest(email(owner), "OldPass123"));
        var foreign = auth.login(new LoginRequest(email(stranger), "OldPass123"));
        var jwt = app.getBean(JwtService.class);
        var otherId = jwt.parseAccessToken(two.accessToken()).orElseThrow().familyId();
        var foreignId = jwt.parseAccessToken(foreign.accessToken()).orElseThrow().familyId();
        try (var client = HttpClient.newHttpClient()) {
            var csrf = csrf(client);
            var list = http(client, "GET", "/api/v1/auth/sessions", null, null, null, one.accessToken());
            assertEquals(200, list.statusCode(), list.body());
            assertEquals(2, json(list.body()).size());
            assertFalse(list.body().contains(foreignId.toString()));
            assertTrue(list.body().contains(otherId.toString()));
            assertTrue(list.body().contains("\"current\":true"));
            assertFalse(list.body().contains(two.refreshToken()));
            assertEquals(404, http(client, "DELETE", "/api/v1/auth/sessions/" + foreignId,
                    null, csrf.cookie(), csrf.token(), one.accessToken()).statusCode());
            assertTrue(acceptedAccess(foreign.accessToken()));
            assertEquals(403, http(client, "DELETE", "/api/v1/auth/sessions/" + otherId,
                    null, csrf.cookie(), null, one.accessToken()).statusCode());
            assertEquals(204, http(client, "DELETE", "/api/v1/auth/sessions/" + otherId,
                    null, csrf.cookie(), csrf.token(), one.accessToken()).statusCode());
            assertTrue(acceptedAccess(one.accessToken()));
            assertFalse(acceptedAccess(two.accessToken()));
            assertEquals(1, json(http(client, "GET", "/api/v1/auth/sessions",
                    null, null, null, one.accessToken()).body()).size());
            assertEquals(204, http(client, "POST", "/api/v1/auth/logout-all",
                    null, csrf.cookie(), csrf.token(), one.accessToken()).statusCode());
            assertFalse(acceptedAccess(one.accessToken()));
            assertTrue(acceptedAccess(foreign.accessToken()));
        }
    }

    @Test
    void expiredFamiliesAreCleanedButActiveRotatedHashesRemain() {
        long owner = account();
        var auth = app.getBean(AuthService.class);
        var initial = auth.login(new LoginRequest(email(owner), "OldPass123"));
        var rotated = auth.refresh(initial.refreshToken());
        var family = app.getBean(JwtService.class).parseAccessToken(rotated.accessToken()).orElseThrow().familyId();
        var service = app.getBean(ru.shturmanai.service.SessionService.class);
        service.cleanup();
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*)::int FROM refresh_tokens WHERE family_id=?", Integer.class, family));
        jdbc.update("UPDATE refresh_tokens SET expires_at=(now() AT TIME ZONE 'UTC')-interval '1 minute', family_expires_at=(now() AT TIME ZONE 'UTC')-interval '1 minute' WHERE family_id=?", family);
        service.cleanup();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*)::int FROM refresh_tokens WHERE family_id=?", Integer.class, family));
    }

    @Test
    void participantMayReadButCannotChangeArchiveDeleteShareOrExportTrip() throws Exception {
        long owner = account(), member = account(), stranger = account(), another = user();
        long tripId = trip(owner);
        var access = app.getBean(ru.shturmanai.service.TripAccessService.class);
        access.acceptInvitation(member, access.createInvitation(owner, tripId).token());
        access.acceptInvitation(another, access.createInvitation(owner, tripId).token());
        assertEquals(3, access.members(member, tripId).size());
        var auth = app.getBean(AuthService.class);
        var memberJwt = auth.login(new LoginRequest(email(member), "OldPass123")).accessToken();
        var ownerJwt = auth.login(new LoginRequest(email(owner), "OldPass123")).accessToken();
        var strangerJwt = auth.login(new LoginRequest(email(stranger), "OldPass123")).accessToken();
        String path = "/api/v1/trips/" + tripId;
        String valid = "{\"title\":\"Changed\",\"version\":" + routeVersion(tripId) + "}";
        try (var client = HttpClient.newHttpClient()) {
            assertEquals(200, http(client, "GET", path, null, null, null, memberJwt).statusCode());
            var visible = http(client, "GET", "/api/v1/trips", null, null, null, memberJwt);
            assertEquals(200, visible.statusCode());
            assertEquals(1, json(visible.body()).path("content").size(), visible.body());
            assertEquals("PARTICIPANT", json(visible.body()).path("content").get(0).path("myRole").asString());
            assertEquals(404, http(client, "GET", path, null, null, null, strangerJwt).statusCode());
            assertEquals(403, http(client, "PATCH", path, valid, null, null, memberJwt).statusCode());
            assertEquals(403, http(client, "POST", path + "/archive", null, null, null, memberJwt).statusCode());
            assertEquals(403, http(client, "DELETE", path, null, null, null, memberJwt).statusCode());
            assertEquals(403, http(client, "POST", path + "/share-links", "{}", null, null, memberJwt).statusCode());
            assertEquals(403, http(client, "POST", path + "/exports/pdf", null, null, null, memberJwt).statusCode());
            assertEquals(403, http(client, "POST", path + "/weather-advice", null, null, null, memberJwt).statusCode());
            assertEquals(404, http(client, "PATCH", path, valid, null, null, strangerJwt).statusCode());
            assertEquals(200, http(client, "PATCH", path, valid, null, null, ownerJwt).statusCode());
            access.removeMember(owner, tripId, member);
            assertEquals(404, http(client, "GET", path, null, null, null, memberJwt).statusCode());
            assertEquals(404, http(client, "DELETE", path, null, null, null, memberJwt).statusCode());
            assertEquals(200, http(client, "GET", path, null, null, null, ownerJwt).statusCode());
        }
    }

    @Test
    void separateInvitationsCannotOverfillGroupAndOwnerCountsInLimit() throws Exception {
        long owner = user(), tripId = trip(owner);
        var access = app.getBean(ru.shturmanai.service.TripAccessService.class);
        for (int i=0; i<4; i++) access.acceptInvitation(user(), access.createInvitation(owner, tripId).token());
        assertEquals(5, access.members(owner, tripId).size());
        String first = access.createInvitation(owner, tripId).token(), second = access.createInvitation(owner, tripId).token();
        long left = user(), right = user();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> tryAccept(access, left, first, barrier));
            var b = pool.submit(() -> tryAccept(access, right, second, barrier));
            assertNotEquals(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
        assertEquals(6, access.members(owner, tripId).size());
        assertThrows(ru.shturmanai.exception.BusinessRuleException.class, () -> access.createInvitation(owner, tripId));
        assertEquals(5, jdbc.queryForObject("SELECT COUNT(*)::int FROM invitations WHERE trip_id=? AND used_at IS NOT NULL", Integer.class, tripId));
    }

    private boolean tryAccept(ru.shturmanai.service.TripAccessService access, long user, String token, CyclicBarrier barrier) throws Exception {
        barrier.await(10, TimeUnit.SECONDS);
        try { access.acceptInvitation(user, token); return true; }
        catch (ru.shturmanai.exception.BusinessRuleException e) { return false; }
    }

    @Test
    void externalClaimPreventsRepeatAfterUncertainCallAndAllowsSafePreflightRetry() throws Exception {
        long owner = user();
        String key = key();
        var calls = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> idempotency.executeExternal(owner, "chat:test", key, "same", String.class, mark -> {
                mark.run(); calls.incrementAndGet(); entered.countDown();
                try { if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("timeout"); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
                return "reply";
            }));
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                assertEquals("IDEMPOTENCY_IN_PROGRESS", assertThrows(IdempotencyException.class,
                        () -> idempotency.executeExternal(owner, "chat:test", key, "same", String.class, mark -> "duplicate")).getCode());
            } finally { release.countDown(); }
            assertEquals("reply", first.get(15, TimeUnit.SECONDS).value());
        }
        assertTrue(idempotency.executeExternal(owner, "chat:test", key, "same", String.class, mark -> "duplicate").replay());
        assertEquals(1, calls.get());
        String uncertain = key();
        assertThrows(IllegalStateException.class, () -> idempotency.executeExternal(owner, "chat:test", uncertain,
                "same", String.class, mark -> { mark.run(); throw new IllegalStateException("lost response"); }));
        assertEquals("IDEMPOTENCY_IN_PROGRESS", assertThrows(IdempotencyException.class,
                () -> idempotency.executeExternal(owner, "chat:test", uncertain, "same", String.class, mark -> "duplicate")).getCode());
        String safe = key();
        assertThrows(IllegalStateException.class, () -> idempotency.executeExternal(owner, "chat:test", safe,
                "same", String.class, mark -> { throw new IllegalStateException("preflight"); }));
        assertFalse(idempotency.executeExternal(owner, "chat:test", safe, "same", String.class, mark -> "ok").replay());
    }

    private ru.shturmanai.ai.TripPreparation.Fields preparationFields() {
        return new ru.shturmanai.ai.TripPreparation.Fields("Казань",LocalDate.of(2027,5,10),LocalDate.of(2027,5,11),
                new java.math.BigDecimal("25000"),2,0,List.of("история"),ru.shturmanai.ai.Pace.SLOW,"WALK",5);
    }

    private ru.shturmanai.service.TripPreparationService preparationWith(
            ru.shturmanai.ai.AiClient ai,boolean aiEnabled) {
        var realTrips=app.getBean(ru.shturmanai.service.TripService.class);
        var fakeTrips=org.mockito.Mockito.mock(ru.shturmanai.service.TripService.class);
        org.mockito.Mockito.when(fakeTrips.create(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation->realTrips.createFromPublication(invocation.getArgument(0),invocation.getArgument(1),
                        new ru.shturmanai.integration.geocoding.GeocodeResult("Казань",new java.math.BigDecimal("55.79"),
                                new java.math.BigDecimal("49.10"),"Europe/Moscow")));
        var switches=org.mockito.Mockito.mock(ru.shturmanai.service.SwitchService.class);
        org.mockito.Mockito.when(switches.isEnabled(ru.shturmanai.entity.ServiceSwitch.Service.AI)).thenReturn(aiEnabled);
        return new ru.shturmanai.service.TripPreparationService(app.getBean(ru.shturmanai.service.TripPreparationStore.class),
                idempotency,fakeTrips,app.getBean(QuotaService.class),risks(),switches,ai,
                app.getBean(tools.jackson.databind.json.JsonMapper.class));
    }

    @Test
    void preparationManualFormIsPrivateVersionedAndCreatesExactlyOneDraftWithoutJob() {
        long owner=user(),stranger=user();
        var service=app.getBean(ru.shturmanai.service.TripPreparationService.class);
        var ai=org.mockito.Mockito.mock(ru.shturmanai.ai.AiClient.class);
        var fake=preparationWith(ai,true);
        var draft=service.start(owner);
        assertEquals(draft.id(),service.start(owner).id());
        assertThrows(ru.shturmanai.exception.NotFoundException.class,()->service.get(stranger,draft.id()));
        var form=new ru.shturmanai.service.TripPreparationService.TurnRequest(draft.version(),preparationFields(),null,false,false,false);
        String key=UUID.randomUUID().toString();
        var ready=fake.turn(owner,draft.id(),form,key);
        assertTrue(ready.readyToConfirm());
        assertEquals(ready,fake.turn(owner,draft.id(),form,key));
        assertThrows(ru.shturmanai.exception.ConflictException.class,()->fake.turn(owner,draft.id(),form,UUID.randomUUID().toString()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM trips WHERE owner_id=?",Integer.class,owner));
        var confirm=new ru.shturmanai.service.TripPreparationService.ConfirmRequest(ready.version(),true);
        String createKey=UUID.randomUUID().toString();
        var created=fake.confirm(owner,draft.id(),confirm,createKey);
        assertEquals(created,fake.confirm(owner,draft.id(),confirm,createKey));
        assertEquals(created,fake.confirm(owner,draft.id(),confirm,UUID.randomUUID().toString()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*)::int FROM trips WHERE owner_id=?",Integer.class,owner));
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM trips WHERE id=?",String.class,created.tripId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM ai_generation_jobs WHERE trip_id=?",Integer.class,created.tripId()));
        assertEquals("CREATED",service.get(owner,draft.id()).state());
        org.mockito.Mockito.verifyNoInteractions(ai);
    }

    @Test
    void preparationAiFailureRequiresExplicitManualReviewAndNoAutomaticTrip() {
        long owner=user();
        var service=app.getBean(ru.shturmanai.service.TripPreparationService.class);
        var ai=org.mockito.Mockito.mock(ru.shturmanai.ai.AiClient.class);
        var draft=service.start(owner);
        var fake=preparationWith(ai,true);
        var message=new ru.shturmanai.service.TripPreparationService.TurnRequest(draft.version(),preparationFields(),"Хочу в Казань",false,false,true);
        org.mockito.Mockito.when(ai.prepareTrip(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new ru.shturmanai.ai.AiResponseException("test invalid"));
        String key=UUID.randomUUID().toString();
        var review=fake.turn(owner,draft.id(),message,key);
        assertEquals("MANUAL_AI_INVALID",review.mode());
        assertFalse(review.readyToConfirm());
        assertTrue(review.questions().contains("REVIEW_UNRESOLVED_REQUIREMENTS"));
        assertEquals(review,fake.turn(owner,draft.id(),message,key));
        org.mockito.Mockito.verify(ai,org.mockito.Mockito.times(1)).prepareTrip(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
        assertThrows(BadRequestException.class,()->fake.confirm(owner,draft.id(),
                new ru.shturmanai.service.TripPreparationService.ConfirmRequest(review.version(),true),UUID.randomUUID().toString()));
        var ready=fake.turn(owner,draft.id(),new ru.shturmanai.service.TripPreparationService.TurnRequest(
                review.version(),preparationFields(),null,true,false,false),UUID.randomUUID().toString());
        assertTrue(ready.readyToConfirm());
        assertEquals("CANCELLED",service.cancel(owner,draft.id(),ready.version()).state());
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM trips WHERE owner_id=?",Integer.class,owner));
        assertFalse(service.get(owner,draft.id()).readyToConfirm());
    }

    @Test
    void preparationAiHintsArePersistedOnlyAfterConfirmationAndDisabledAiDoesNotCallModel() {
        long owner=user();
        var service=app.getBean(ru.shturmanai.service.TripPreparationService.class);
        var ai=org.mockito.Mockito.mock(ru.shturmanai.ai.AiClient.class);
        var draft=service.start(owner);
        var fake=preparationWith(ai,false);
        var disabled=fake.turn(owner,draft.id(),new ru.shturmanai.service.TripPreparationService.TurnRequest(
                draft.version(),preparationFields(),"Хочу в Кремль",false,false,true),UUID.randomUUID().toString());
        assertEquals("MANUAL_AI_DISABLED",disabled.mode());
        org.mockito.Mockito.verifyNoInteractions(ai);
        var reviewed=fake.turn(owner,draft.id(),new ru.shturmanai.service.TripPreparationService.TurnRequest(
                disabled.version(),preparationFields(),null,true,false,false),UUID.randomUUID().toString());
        var hint=new ru.shturmanai.ai.TripPreparation.SearchHint(ru.shturmanai.ai.TripPreparation.Kind.NAME,"Кремль",
                ru.shturmanai.ai.TripPreparation.Category.architecture,List.of());
        org.mockito.Mockito.when(ai.prepareTrip(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(new ru.shturmanai.ai.TripPreparation.Extracted(ru.shturmanai.ai.TripPreparation.Fields.empty(),List.of(hint),false));
        fake=preparationWith(ai,true);
        var ready=fake.turn(owner,draft.id(),new ru.shturmanai.service.TripPreparationService.TurnRequest(
                reviewed.version(),null,"Хочу в Кремль",false,false,true),UUID.randomUUID().toString());
        assertTrue(ready.readyToConfirm());
        assertEquals(List.of(hint),ready.searchHints());
        assertEquals(0,jdbc.queryForObject("SELECT count(*)::int FROM trips WHERE owner_id=?",Integer.class,owner));
        var created=fake.confirm(owner,draft.id(),new ru.shturmanai.service.TripPreparationService.ConfirmRequest(
                ready.version(),true),UUID.randomUUID().toString());
        var payload=jdbc.queryForObject("SELECT search_hints FROM trips WHERE id=?",String.class,created.tripId());
        assertEquals(List.of(hint),ru.shturmanai.ai.TripPreparation.readHints(payload,app.getBean(tools.jackson.databind.json.JsonMapper.class)));
        assertFalse(jdbc.queryForObject("SELECT payload FROM trip_preparations WHERE owner_id=?",String.class,owner).contains("Кремль"));
    }
}
