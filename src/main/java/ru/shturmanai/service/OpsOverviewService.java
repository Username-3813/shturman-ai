package ru.shturmanai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.BadRequestException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Агрегаты по фиксированному окну UTC. Ни payload, ни ID пользователей не покидают запросы. */
@Service
public class OpsOverviewService {
    private final JdbcTemplate jdbc;
    private final OpsRuntimeMetrics metrics;
    private final int maxConcurrent,maxWaiting;
    private final long queueTimeout,jobTimeout;
    private final boolean polling;

    public OpsOverviewService(JdbcTemplate jdbc,OpsRuntimeMetrics metrics,
            @Value("${app.generation.max-concurrent:2}") int maxConcurrent,
            @Value("${app.generation.max-waiting:20}") int maxWaiting,
            @Value("${app.generation.queue-timeout-seconds:300}") long queueTimeout,
            @Value("${app.ai.job-timeout-seconds:600}") long jobTimeout,
            @Value("${app.generation.polling-enabled:true}") boolean polling) {
        this.jdbc=jdbc;this.metrics=metrics;this.maxConcurrent=Math.max(1,maxConcurrent);this.maxWaiting=Math.max(1,maxWaiting);
        this.queueTimeout=Math.max(1,queueTimeout);this.jobTimeout=Math.max(1,jobTimeout);this.polling=polling;
    }

    public record Accounts(long total,long verified,long createdInWindow,long verifiedInWindow,long restrictedNow) {}
    public record Trips(long total,long createdInWindow,Map<String,Long> byStatus) {}
    public record Activity(long userChatMessages,long expensesCreated,long pendingPublications,long openReports) {}
    public record Queue(long pending,long running,int maxWaiting,int maxConcurrent,boolean pollingEnabled,
                        Long oldestPendingSeconds,Long oldestRunningSeconds,long overduePending,long overdueRunning,
                        long queueTimeoutSeconds,long jobTimeoutSeconds) {}
    public record Jobs(long createdInWindow,Map<String,Long> finishedByStatus,Map<String,Long> selectionModes,
                       long timedExecutions,Double meanExecutionSeconds,Double maxExecutionSeconds,
                       long timedWaits,Double meanWaitSeconds) {}
    public record ProviderRow(String provider,String operation,String status,long calls,BigDecimal boundKopecks,BigDecimal accountedKopecks) {}
    public record Overview(Instant fromInclusive,Instant toExclusive,int days,Accounts accounts,Trips trips,Activity activity,
                           Queue queue,Jobs jobs,List<ProviderRow> providerUsage,long unresolvedProviderCalls,
                           Map<String,Long> weatherMonitorStates,OpsRuntimeMetrics.RuntimeSnapshot runtime,List<String> alerts) {}

    public static void validateDays(int days) {
        if(days!=1 && days!=7 && days!=30) throw new BadRequestException("Период статистики: 1, 7 или 30 суток");
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=10)
    public Overview overview(int days) {
        validateDays(days);
        Instant to=Instant.now(),from=to.minus(Duration.ofDays(days));
        LocalDateTime a=LocalDateTime.ofInstant(from,ZoneOffset.UTC),b=LocalDateTime.ofInstant(to,ZoneOffset.UTC);
        OffsetDateTime az=from.atOffset(ZoneOffset.UTC),bz=to.atOffset(ZoneOffset.UTC);
        var accounts=jdbc.queryForObject("""
                SELECT count(*) total,count(email_verified_at) verified,
                       count(*) FILTER(WHERE created_at>=? AND created_at<?) created,
                       count(*) FILTER(WHERE email_verified_at>=? AND email_verified_at<?) verified_window,
                       (SELECT count(*) FROM account_restrictions WHERE expires_at IS NULL OR expires_at>?) restricted
                FROM users
                """,(rs,n)->new Accounts(rs.getLong("total"),rs.getLong("verified"),rs.getLong("created"),
                rs.getLong("verified_window"),rs.getLong("restricted")),a,b,a,b,bz);
        var tripCounts=group("SELECT status,count(*) FROM trips GROUP BY status",TripStatus.values());
        var trips=new Trips(tripCounts.values().stream().mapToLong(Long::longValue).sum(),
                count("SELECT count(*) FROM trips WHERE created_at>=? AND created_at<?",a,b),tripCounts);
        var activity=new Activity(count("SELECT count(*) FROM chat_messages WHERE sender_type='USER' AND created_at>=? AND created_at<?",a,b),
                count("SELECT count(*) FROM expenses WHERE created_at>=? AND created_at<?",a,b),
                count("SELECT count(*) FROM route_publications WHERE status='PENDING'"),
                count("SELECT count(*) FROM route_publication_reports WHERE status='OPEN'"));
        var queue=jdbc.queryForObject("""
                SELECT count(*) FILTER(WHERE status='PENDING') pending,count(*) FILTER(WHERE status='RUNNING') running,
                       min(created_at) FILTER(WHERE status='PENDING') oldest_pending,
                       min(started_at) FILTER(WHERE status='RUNNING') oldest_running,
                       count(*) FILTER(WHERE status='PENDING' AND created_at<=?) overdue_pending,
                       count(*) FILTER(WHERE status='RUNNING' AND (started_at IS NULL OR started_at<=?)) overdue_running
                FROM ai_generation_jobs WHERE status IN ('PENDING','RUNNING')
                """,(rs,n)->new Queue(rs.getLong("pending"),rs.getLong("running"),maxWaiting,maxConcurrent,polling,
                age(b,rs.getObject("oldest_pending",LocalDateTime.class)),age(b,rs.getObject("oldest_running",LocalDateTime.class)),
                rs.getLong("overdue_pending"),rs.getLong("overdue_running"),queueTimeout,jobTimeout),
                b.minusSeconds(queueTimeout),b.minusSeconds(jobTimeout));
        var finished=group("SELECT status,count(*) FROM ai_generation_jobs WHERE status IN ('SUCCEEDED','PARTIAL','FAILED','DEAD') AND finished_at>=? AND finished_at<? GROUP BY status",
                new AiJobStatus[]{AiJobStatus.SUCCEEDED,AiJobStatus.PARTIAL,AiJobStatus.FAILED,AiJobStatus.DEAD},a,b);
        var modes=group("SELECT selection_mode,count(*) FROM ai_generation_jobs WHERE status IN ('SUCCEEDED','PARTIAL') AND selection_mode IS NOT NULL AND finished_at>=? AND finished_at<? GROUP BY selection_mode",
                SelectionMode.values(),a,b);
        long created=count("SELECT count(*) FROM ai_generation_jobs WHERE created_at>=? AND created_at<?",a,b);
        var jobs=jdbc.queryForObject("""
                SELECT count(*) FILTER(WHERE started_at IS NOT NULL AND finished_at>=started_at) executions,
                       avg(extract(epoch FROM finished_at-started_at)) FILTER(WHERE started_at IS NOT NULL AND finished_at>=started_at) mean_execution,
                       max(extract(epoch FROM finished_at-started_at)) FILTER(WHERE started_at IS NOT NULL AND finished_at>=started_at) max_execution,
                       count(*) FILTER(WHERE started_at IS NOT NULL AND started_at>=created_at) waits,
                       avg(extract(epoch FROM started_at-created_at)) FILTER(WHERE started_at IS NOT NULL AND started_at>=created_at) mean_wait
                FROM ai_generation_jobs WHERE status IN ('SUCCEEDED','PARTIAL','FAILED','DEAD') AND finished_at>=? AND finished_at<?
                """,(rs,n)->new Jobs(created,finished,modes,rs.getLong("executions"),
                nullableDouble(rs,"mean_execution"),nullableDouble(rs,"max_execution"),rs.getLong("waits"),
                nullableDouble(rs,"mean_wait")),a,b);
        var providers=jdbc.query("""
                SELECT provider,operation,status,count(*) calls,sum(bound_kopecks) bound,sum(accounted_kopecks) accounted
                FROM provider_usage WHERE created_at>=? AND created_at<? GROUP BY provider,operation,status
                ORDER BY provider,operation,status
                """,(rs,n)->new ProviderRow(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),
                rs.getBigDecimal(5),rs.getBigDecimal(6)),az,bz);
        long unresolved=count("SELECT count(*) FROM provider_usage WHERE status IN ('SENT','PENDING_RECONCILIATION')");
        var weather=new LinkedHashMap<String,Long>();
        for(String state:List.of("RUNNING","READY","INCOMPLETE","UNAVAILABLE","FAILED","LIMIT")) weather.put(state,0L);
        jdbc.query("SELECT state,count(*) FROM weather_monitors GROUP BY state",rs->{weather.put(rs.getString(1),rs.getLong(2));});
        var alerts=new ArrayList<String>();
        if(!polling && queue.pending()>0) alerts.add("QUEUE_POLLING_DISABLED");
        if(queue.pending()>=maxWaiting) alerts.add("QUEUE_FULL");
        if(queue.overduePending()>0 || queue.overdueRunning()>0) alerts.add("QUEUE_OVERDUE");
        if(count("SELECT count(*) FROM provider_usage WHERE status='PENDING_RECONCILIATION'")>0) alerts.add("PROVIDER_RECONCILIATION_REQUIRED");
        return new Overview(from,to,days,accounts,trips,activity,queue,jobs,List.copyOf(providers),unresolved,
                Collections.unmodifiableMap(weather),metrics.snapshot(),List.copyOf(alerts));
    }
    private long count(String sql,Object... args) {return jdbc.queryForObject(sql,Long.class,args);}
    private Map<String,Long> group(String sql,Enum<?>[] statuses,Object... args) {
        var map=new LinkedHashMap<String,Long>();
        for(var status:statuses) map.put(status.name(),0L);
        jdbc.query(sql,rs->{map.put(rs.getString(1),rs.getLong(2));},args);
        return Collections.unmodifiableMap(map);
    }
    static Long age(LocalDateTime now,LocalDateTime at) {return at==null?null:Math.max(0,Duration.between(at,now).getSeconds());}
    private static Double nullableDouble(java.sql.ResultSet rs,String key) throws java.sql.SQLException {
        double value=rs.getDouble(key);return rs.wasNull()?null:value;
    }
}
