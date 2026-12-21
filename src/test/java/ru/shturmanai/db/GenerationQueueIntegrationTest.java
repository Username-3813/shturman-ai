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
import ru.shturmanai.service.IdempotencyService;
import ru.shturmanai.service.ItineraryService;
import ru.shturmanai.service.provider.ProviderCallContext;
import ru.shturmanai.service.provider.ProviderCallGate;
import ru.shturmanai.service.provider.ProviderOperation;
import ru.shturmanai.service.provider.ProviderBudgetService;
import ru.shturmanai.exception.ProviderBudgetException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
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
                "--app.export.dir=" + exports.toAbsolutePath());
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
        jdbc.execute("TRUNCATE users, trips, ai_generation_jobs, usage_counters, idempotency_records, provider_usage, provider_budget_thresholds RESTART IDENTITY CASCADE");
        jdbc.update("DELETE FROM app_settings WHERE key LIKE 'app.provider-budget.%'");
        jdbc.update("UPDATE service_switches SET enabled=true");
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

    private long user() {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, full_name, created_at, updated_at)
                VALUES (?, 'hash', 'Test', NOW(), NOW()) RETURNING id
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

    private String key() { return UUID.randomUUID().toString(); }
    private int quota(long user) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(value), 0)::int FROM usage_counters WHERE scope='USER' AND subject_id=? AND metric='FULL_GENERATION'", Integer.class, user);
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
        assertEquals(1, quota(owner));
        assertTrue(jobs.claimNext().isEmpty());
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
        assertTrue(jobs.claimNext().isEmpty());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_records", Long.class));
        enqueue(owner, trip, key);
        assertEquals(1, quota(owner));
        jdbc.update("DELETE FROM trips WHERE id = ?", trip);
        assertEquals(0, quota(owner));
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
}
