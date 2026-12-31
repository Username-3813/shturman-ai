package ru.shturmanai.service.provider;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.exception.ProviderBudgetException;
import ru.shturmanai.service.AuditService;
import ru.shturmanai.service.auth.AccountRiskService;
import ru.shturmanai.exception.AccountAccessException;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Все резервы сериализованы в PostgreSQL, независимо от количества экземпляров приложения. */
@Service
public class ProviderBudgetService {
    private static final String PERIOD = "(created_at >= ? OR status IN ('SENT','PENDING_RECONCILIATION'))";
    private final JdbcTemplate jdbc;
    private final ProviderBudgetPolicy policy;
    private final ProviderBudgetLock lock;
    private final AuditService audit;
    private final AccountRiskService risks;

    public ProviderBudgetService(JdbcTemplate jdbc, ProviderBudgetPolicy policy, ProviderBudgetLock lock, AuditService audit, AccountRiskService risks) {
        this.jdbc = jdbc;
        this.policy = policy;
        this.lock = lock;
        this.audit = audit;
        this.risks = risks;
    }

    private record Usage(long money, long requests) {}
    private record Scope(String label, String key, String period, String periodKey, OffsetDateTime reset, Usage usage,
                         ProviderBudgetPolicy.Ceiling ceiling) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = AccountAccessException.class)
    public UUID begin(ProviderOperation operation, ProviderCallContext context,
                      int inputBytes, int outputTokens, String model, String endpoint) {
        lock.acquire();
        if (context.userId() == null || !policy.globallyEnabled() || !enabled(operation.service().name())
                || (context.jobId() != null && !enabled("GENERATION"))
                || !Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=?)", Boolean.class, context.userId()))) {
            throw ProviderBudgetException.disabled();
        }
        // Fence the current generation claim in the same transaction as the SENT journal entry.
        if(context.jobId()!=null && context.claimAttempt()!=null && !Boolean.TRUE.equals(jdbc.query("""
                SELECT id FROM ai_generation_jobs WHERE id=? AND status='RUNNING' AND attempt_count=?
                  AND lease_expires_at>(clock_timestamp() AT TIME ZONE 'UTC') FOR UPDATE
                """,(org.springframework.jdbc.core.ResultSetExtractor<Boolean>)rs->rs.next(),context.jobId(),context.claimAttempt())))
            throw new ProviderBudgetException("STALE_GENERATION_CLAIM","Захват задачи генерации устарел",null);
        var category = risks.requireEligible(context.userId());
        if (category == AccountRiskService.Category.NEW) risks.checkNewRisk(context.userId());
        var tariff = policy.tariff(operation, inputBytes, outputTokens, model, endpoint);
        var now = now();
        var day = now.toLocalDate().atStartOfDay().atOffset(ZoneOffset.UTC);
        var month = day.withDayOfMonth(1);
        // Старые незавершённые резервы продолжают занимать каждый новый период до сверки.
        List<Scope> scopes = new ArrayList<>();
        var projectDay = scope("PROJECT", "project", "DAY", day, usage(PERIOD, day));
        scopes.add(projectDay);
        if (category == AccountRiskService.Category.NEW) {
            scopes.add(new Scope("NEW_ACCOUNTS", "project", "DAY", day.toLocalDate().toString(), day.plusDays(1),
                    usage(PERIOD + " AND account_category='NEW'", day),
                    new ProviderBudgetPolicy.Ceiling(projectDay.ceiling().money() * 20 / 100, projectDay.ceiling().requests())));
        }
        scopes.add(scope("PROJECT", "project", "MONTH", month, usage(PERIOD, month)));
        scopes.add(scope("PROVIDER:" + operation.provider(), operation.provider(), "DAY", day,
                usage(PERIOD + " AND provider=?", day, operation.provider())));
        scopes.add(scope("PROVIDER:" + operation.provider(), operation.provider(), "MONTH", month,
                usage(PERIOD + " AND provider=?", month, operation.provider())));
        scopes.add(scope("OPERATION:" + operation.name(), "operation." + operation.key(), "DAY", day,
                usage(PERIOD + " AND operation=?", day, operation.name())));
        scopes.add(scope("OPERATION:" + operation.name(), "operation." + operation.key(), "MONTH", month,
                usage(PERIOD + " AND operation=?", month, operation.name())));
        scopes.add(scope("USER:" + context.userId(), "user", "DAY", day,
                usage(PERIOD + " AND user_id=?", day, context.userId())));
        if (context.jobId() != null) {
            scopes.add(new Scope("JOB:" + context.jobId(), "generation", "JOB", context.jobId().toString(), null,
                    usage("job_id=?", context.jobId()), policy.limit("generation", "job")));
        }
        Long retry = null;
        for (Scope s : scopes) {
            if (s.usage().money() > s.ceiling().money()
                    || tariff.boundKopecks() > s.ceiling().money() - s.usage().money()
                    || s.usage().requests() >= s.ceiling().requests()) {
                if (s.reset() == null) {
                    throw new ProviderBudgetException("PROVIDER_BUDGET_LIMIT",
                            "Достигнут предел расходов или обращений задачи генерации", null);
                }
                long seconds = Math.max(1L, Duration.between(now, s.reset()).toSeconds() + 1);
                retry = retry == null ? seconds : Math.max(retry, seconds);
            }
        }
        if (retry != null) {
            throw new ProviderBudgetException("PROVIDER_BUDGET_LIMIT",
                    "Достигнут предел расходов или количества обращений к внешним сервисам", retry);
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO provider_usage
                (id, provider, operation, user_id, job_id, status, bound_kopecks, accounted_kopecks,
                 tariff_reference, created_at, updated_at, account_category)
                VALUES (?,?,?,?,?,'SENT',?,?,?,?,?,?)
                """, id, operation.provider(), operation.name(), context.userId(), context.jobId(),
                tariff.boundKopecks(), tariff.boundKopecks(), tariff.reference(), now, now, category.name());
        for (Scope s : scopes) {
            thresholds(s, "MONEY", s.usage().money() + tariff.boundKopecks(), s.ceiling().money());
            thresholds(s, "REQUESTS", s.usage().requests() + 1, s.ceiling().requests());
        }
        return id;
    }

    private boolean enabled(String service) {
        return jdbc.query("SELECT enabled FROM service_switches WHERE service=?",
                rs -> rs.next() && rs.getBoolean(1), service);
    }

    private OffsetDateTime now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs, row) ->
                rs.getObject(1, OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC));
    }

    private Scope scope(String label, String key, String period, OffsetDateTime start, Usage usage) {
        return new Scope(label, key, period, start.toLocalDate().toString(),
                period.equals("DAY") ? start.plusDays(1) : start.plusMonths(1), usage, policy.limit(key, period));
    }

    private Usage usage(String where, Object... args) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(accounted_kopecks),0)::bigint, COUNT(*) FROM provider_usage WHERE " + where,
                (rs, row) -> new Usage(rs.getLong(1), rs.getLong(2)), args);
    }

    private void thresholds(Scope s, String metric, long used, long limit) {
        if (limit == 0) return;
        for (int threshold : new int[]{50, 75, 90, 100}) {
            if (used * 100 >= limit * threshold) {
                jdbc.update("""
                        INSERT INTO provider_budget_thresholds(scope,period,period_key,metric,threshold,used,limit_value)
                        VALUES (?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                        """, s.label(), s.period(), s.periodKey(), metric, threshold, used, limit);
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finish(UUID id, boolean responseReceived) {
        lock.acquire();
        jdbc.update("UPDATE provider_usage SET status=?, updated_at=clock_timestamp() WHERE id=? AND status='SENT'",
                responseReceived ? "ESTIMATED" : "PENDING_RECONCILIATION", id);
    }

    /** Только после сверки с подтверждённым счётом. Никакого автоматического возврата средств. */
    @Transactional
    public void reconcile(UUID id, Long actualKopecks, String reason, Long operatorId) {
        if (actualKopecks == null || actualKopecks < 0 || actualKopecks > 1_000_000_000_000L
                || reason == null || reason.isBlank() || reason.length() > 500 || operatorId == null) {
            throw new BadRequestException("Укажи подтверждённую сумму в копейках и причину сверки (до 500 символов)");
        }
        lock.acquire();
        var rows = jdbc.queryForList("SELECT status,accounted_kopecks,updated_at FROM provider_usage WHERE id=?", id);
        if (rows.isEmpty()) throw new NotFoundException("Запись расходов не найдена");
        var row = rows.getFirst();
        if ("CONFIRMED".equals(row.get("status"))) {
            if (((Number) row.get("accounted_kopecks")).longValue() == actualKopecks) return;
            throw new ConflictException("Запись уже сверена");
        }
        // Нельзя подтвердить ещё выполняющийся запрос. После сбоя процесса SENT остаётся зарезервированным.
        int updated = jdbc.update("""
                UPDATE provider_usage SET status='CONFIRMED',accounted_kopecks=?,reconciled_by=?,
                  reconciliation_reason=?,updated_at=clock_timestamp()
                WHERE id=? AND (status<>'SENT' OR updated_at < clock_timestamp()-interval '15 minutes')
                """, actualKopecks, operatorId, reason, id);
        if (updated != 1) throw new ConflictException("Обращение ещё выполняется, повтори сверку позже");
        audit.record(operatorId, AuditEvent.ActorType.OPS, "PROVIDER_COST_RECONCILED", "PROVIDER_USAGE",
                id, Map.of("previousKopecks", row.get("accounted_kopecks"), "actualKopecks", actualKopecks));
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> calls(int limit, int offset) {
        return jdbc.queryForList("SELECT * FROM provider_usage ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",
                Math.max(1, Math.min(200, limit)), Math.max(0, offset));
    }

    @Transactional(readOnly = true)
    public Map<String,Object> summary() {
        var day = now().toLocalDate().atStartOfDay().atOffset(ZoneOffset.UTC);
        var month = day.withDayOfMonth(1);
        var newUsage = usage(PERIOD + " AND account_category='NEW'", day);
        return Map.of("currency", "RUB", "periodTimezone", "UTC", "enabled", policy.globallyEnabled(),
                "day", summaryFor(day), "month", summaryFor(month),
                "newAccountsDay", Map.of("accountedKopecks", newUsage.money(), "requests", newUsage.requests()), "newAccountsSharePercent", 20,
                "thresholds", jdbc.queryForList("SELECT * FROM provider_budget_thresholds ORDER BY created_at DESC LIMIT 200"));
    }

    private List<Map<String,Object>> summaryFor(OffsetDateTime start) {
        return jdbc.queryForList("SELECT provider, COUNT(*) AS requests, COALESCE(SUM(accounted_kopecks),0) AS accounted_kopecks, "
                + "COUNT(*) FILTER (WHERE status IN ('SENT','PENDING_RECONCILIATION')) AS uncertain_requests "
                + "FROM provider_usage WHERE " + PERIOD + " GROUP BY GROUPING SETS ((provider),())", start);
    }
}
