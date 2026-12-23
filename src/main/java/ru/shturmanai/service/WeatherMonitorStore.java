package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.WeatherMonitorResponse;
import ru.shturmanai.dto.response.WeatherRebuildPreviewResponse.Risk;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.*;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

@Service
public class WeatherMonitorStore {
    private static final String METRIC="WEATHER_MONITOR";
    private final JdbcTemplate jdbc;
    private final TripRepository trips;
    private final TripAccessService access;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final UsageCounterRepository counters;
    private final SettingsService settings;
    private final JsonMapper json;

    public WeatherMonitorStore(JdbcTemplate jdbc, TripRepository trips, TripAccessService access,
                               DayPlanRepository days, RoutePointRepository points, UsageCounterRepository counters,
                               SettingsService settings, JsonMapper json) {
        this.jdbc=jdbc; this.trips=trips; this.access=access; this.days=days; this.points=points;
        this.counters=counters; this.settings=settings; this.json=json;
    }

    public record CachedForecast(Instant at, WeatherForecast forecast) {}
    record Claim(UUID id, Trip trip, Instant startedAt, List<WeatherPreviewStore.DaySlots> days,
                 CachedForecast cached, WeatherMonitorPolicy.Cadence cadence) {}
    private record Row(UUID claimId,long claimVersion,String state,Instant lastAttempt,Instant lease,Instant next,
                       Instant lastChecked,Long forecastVersion,Instant forecastAt,String forecast,
                       UUID alertId,Long alertVersion,String signature,String alert,Instant created,
                       Instant observed,Instant read) {}

    /** Короткая транзакция: выбирает и резервирует одну поездку. HTTP выполняется после commit.
     * Блокировка строки trips общая с V25, SKIP LOCKED допускает несколько worker/реплик. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Optional<Claim> claim(Instant now, WeatherMonitorPolicy.Cadence cadence) {
        Long tripId=jdbc.query("""
                WITH p AS (SELECT CAST(? AS TIMESTAMPTZ) AS moment, CAST(? AS INT) AS lead_hours,
                                  CAST(? AS INT) AS interval_hours)
                SELECT t.id FROM trips t
                JOIN users u ON u.id=t.owner_id
                JOIN pg_timezone_names z ON z.name=t.city_timezone
                LEFT JOIN weather_monitors w ON w.trip_id=t.id
                CROSS JOIN p
                CROSS JOIN LATERAL (SELECT
                    (t.start_date + COALESCE(t.arrival_time,TIME '00:00')) AT TIME ZONE z.name AS arrival,
                    ((t.end_date + COALESCE(t.departure_time,TIME '00:00'))
                       + CASE WHEN t.departure_time IS NULL THEN interval '1 day' ELSE interval '0' END) AT TIME ZONE z.name AS departure) trip_window
                WHERE t.status IN ('READY','ACTIVE') AND u.email_verified_at IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM account_restrictions r WHERE r.user_id=u.id
                    AND r.state IN ('BLOCKED','CHALLENGE_REQUIRED')
                    AND (r.expires_at IS NULL OR r.expires_at>p.moment))
                  AND p.moment >= trip_window.arrival-make_interval(hours=>p.lead_hours)
                  AND p.moment < trip_window.departure
                  AND (w.next_check_at IS NULL OR w.next_check_at<=p.moment
                      OR (w.state IN ('READY','INCOMPLETE') AND w.claim_version<>t.version
                          AND w.last_attempt_at+make_interval(hours=>p.interval_hours)<=p.moment))
                  AND (w.state IS DISTINCT FROM 'RUNNING' OR w.lease_until<=p.moment)
                  AND NOT EXISTS (SELECT 1 FROM weather_rebuild_previews v WHERE v.trip_id=t.id
                      AND v.state='CHECKING' AND v.expires_at>p.moment)
                  AND EXISTS (SELECT 1 FROM day_plans d JOIN route_points rp ON rp.day_plan_id=d.id
                    WHERE d.trip_id=t.id AND d.date BETWEEN t.start_date AND t.end_date
                      AND rp.exposure<>'INDOOR' AND NOT rp.visited AND rp.end_time>rp.start_time
                      AND (d.date+rp.end_time)>(p.moment AT TIME ZONE z.name))
                ORDER BY COALESCE(w.next_check_at,trip_window.arrival-make_interval(hours=>p.lead_hours)),t.id
                LIMIT 1 FOR UPDATE OF t SKIP LOCKED
                """,rs->rs.next()?rs.getLong(1):null,utc(now),cadence.leadHours(),cadence.intervalHours());
        if (tripId==null) return Optional.empty();
        Trip trip=trips.findByIdForUpdate(tripId).orElseThrow();
        Row old=row(tripId);
        // Повторная проверка в новой SQL-команде после взятия блока: могли завершить ручной запрос.
        if (!eligible(trip,now,cadence) || manualRunning(tripId,now)
                || (old!=null && ("RUNNING".equals(old.state()) && old.lease().isAfter(now)
                   || old.next().isAfter(now) && (!Set.of("READY","INCOMPLETE").contains(old.state())
                     || Objects.equals(old.claimVersion(),trip.getVersion()) || old.lastAttempt().plus(Duration.ofHours(cadence.intervalHours())).isAfter(now)))))
            return Optional.empty();

        var cached=manualForecast(trip,now,cadence);
        UUID id=UUID.randomUUID();
        Instant next=WeatherMonitorPolicy.next(trip,now,now,cadence,false);
        boolean allowed=cached!=null || counters.tryConsumeNative("USER",trip.getOwnerId(),"DAY",
                LocalDate.ofInstant(now,ZoneOffset.UTC),METRIC,1,cadence.dailyLimit())==1;
        if (!allowed) next=LocalDate.ofInstant(now,ZoneOffset.UTC).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO weather_monitors(trip_id,claim_id,claim_version,state,last_attempt_at,lease_until,next_check_at)
                VALUES (?,?,?,?,?,?,?)
                ON CONFLICT(trip_id) DO UPDATE SET claim_id=excluded.claim_id,claim_version=excluded.claim_version,
                  state=excluded.state,last_attempt_at=excluded.last_attempt_at,lease_until=excluded.lease_until,
                  next_check_at=excluded.next_check_at
                """,tripId,id,trip.getVersion(),allowed?"RUNNING":"LIMIT",utc(now),
                utc(allowed?now.plusSeconds(600):now),utc(next));
        if (!allowed) return Optional.empty();
        LocalDate today=LocalDate.ofInstant(now,ZoneId.of(trip.getCityTimezone()));
        var slots=days.findByTripIdOrderByDayNumber(tripId).stream()
                .filter(d->!d.getDate().isBefore(today) && !d.getDate().isBefore(trip.getStartDate())
                        && !d.getDate().isAfter(trip.getEndDate()))
                .map(d->new WeatherPreviewStore.DaySlots(d.getId(),d.getDate(),
                        List.copyOf(points.findByDayPlanIdOrderByOrderIndex(d.getId())))).toList();
        return Optional.of(new Claim(id,trip,now,slots,cached,cadence));
    }

    private boolean eligible(Trip trip, Instant now, WeatherMonitorPolicy.Cadence cadence) {
        return (trip.getStatus()==TripStatus.READY || trip.getStatus()==TripStatus.ACTIVE)
                && !now.isBefore(WeatherMonitorPolicy.arrival(trip).minus(Duration.ofHours(cadence.leadHours())))
                && now.isBefore(WeatherMonitorPolicy.departure(trip));
    }

    private boolean manualRunning(long tripId, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM weather_rebuild_previews WHERE trip_id=?
                  AND state='CHECKING' AND expires_at>?)
                """,Boolean.class,tripId,utc(now)));
    }

    private CachedForecast manualForecast(Trip trip, Instant now, WeatherMonitorPolicy.Cadence cadence) {
        var payload=jdbc.query("""
                SELECT payload FROM weather_rebuild_previews
                WHERE trip_id=? AND route_version=? AND state IN ('READY','CONFIRMED')
                """,rs->rs.next()?json.readValue(rs.getString(1),WeatherPreviewStore.Payload.class):null,
                trip.getId(),trip.getVersion());
        if (payload==null || !payload.response().forecastAvailable() || payload.forecast()==null) return null;
        Instant at=payload.forecastAt()==null?payload.response().createdAt():payload.forecastAt();
        return fresh(at,now,Math.min(6,cadence.intervalHours()),60)?new CachedForecast(at,payload.forecast()):null;
    }

    /** Вызывается V25 только под блокировкой поездки. Не допускает параллельного почасового HTTP. */
    public CachedForecast forManual(Trip trip, Instant now) {
        var current=row(trip.getId());
        if (current==null) return null;
        if ("RUNNING".equals(current.state()) && current.lease().isAfter(now))
            throw new ConflictException("Фоновая проверка погоды выполняется. Повтори позже");
        if (!Objects.equals(current.forecastVersion(),trip.getVersion()) || current.forecast()==null
                || !fresh(current.forecastAt(),now,6,600)) return null;
        return new CachedForecast(current.forecastAt(),json.readValue(current.forecast(),WeatherForecast.class));
    }

    private static boolean fresh(Instant at,Instant now,int hours,long remainingSeconds) {
        return at!=null && !at.isAfter(now) && at.plus(Duration.ofHours(hours)).isAfter(now.plusSeconds(remainingSeconds));
    }

    /** Проверяем состояние перед внешним обращением. После него повторно валидируем версию под блоком. */
    @Transactional(propagation=Propagation.REQUIRES_NEW,readOnly=true)
    public void requireCurrent(Claim claim,Instant now) {
        Trip trip=trips.findById(claim.trip().getId()).orElseThrow(()->new RouteChangedException("Поездка удалена"));
        verify(trip,claim,row(trip.getId()),now);
    }

    private void verify(Trip trip,Claim claim,Row row,Instant now) {
        if (!Objects.equals(trip.getVersion(),claim.trip().getVersion()) || !eligible(trip,now,claim.cadence())
                || row==null || !claim.id().equals(row.claimId()) || !"RUNNING".equals(row.state())
                || !row.lease().isAfter(now)) throw new RouteChangedException("Фоновая проверка устарела");
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void complete(Claim claim, Instant now, CachedForecast forecast, WeatherMonitorPolicy.Assessment assessment) {
        long id=claim.trip().getId();
        Trip trip=trips.findByIdForUpdate(id).orElseThrow(()->new RouteChangedException("Поездка удалена"));
        Row old=row(id);
        verify(trip,claim,old,now);
        boolean available=assessment.available();
        String state=!available?"UNAVAILABLE":assessment.incomplete()?"INCOMPLETE":"READY";
        Instant next=WeatherMonitorPolicy.next(trip,now,forecast.at(),claim.cadence(),available);
        // Не сохраняем непригодный снимок как свежий. При отсутствии данных кэш очищается.
        if (available) jdbc.update("""
                UPDATE weather_monitors SET forecast_version=?,forecast_at=?,forecast_payload=? WHERE trip_id=?
                """,trip.getVersion(),utc(forecast.at()),json.writeValueAsString(forecast.forecast()),id);
        else jdbc.update("UPDATE weather_monitors SET forecast_version=NULL,forecast_at=NULL,forecast_payload=NULL WHERE trip_id=?",id);
        var adverse=assessment.adverse();
        if (!adverse.isEmpty()) {
            String signature=signature(adverse);
            boolean same=Objects.equals(old.alertVersion(),trip.getVersion()) && signature.equals(old.signature());
            jdbc.update("""
                    UPDATE weather_monitors SET alert_id=?,alert_version=?,alert_signature=?,alert_payload=?,
                      alert_created_at=?,alert_observed_at=?,alert_read_at=? WHERE trip_id=?
                    """,same?old.alertId():UUID.randomUUID(),trip.getVersion(),signature,json.writeValueAsString(adverse),
                    utc(same?old.created():now),utc(forecast.at()),same?utc(old.read()):null,id);
        } else if (available && !assessment.incomplete()) {
            jdbc.update("""
                    UPDATE weather_monitors SET alert_id=NULL,alert_version=NULL,alert_signature=NULL,alert_payload=NULL,
                      alert_created_at=NULL,alert_observed_at=NULL,alert_read_at=NULL WHERE trip_id=?
                    """,id);
        } // При недоступном/неполном прогнозе не выдаём отсутствие данных за исчезновение риска.
        jdbc.update("""
                UPDATE weather_monitors SET state=?,last_checked_at=?,lease_until=last_attempt_at,next_check_at=?
                WHERE trip_id=? AND claim_id=?
                """,state,utc(now),utc(next),id,claim.id());
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void fail(Claim claim,Instant retryAt) {
        // Не перезаписываем уже завершённую задачу либо lease другого worker.
        jdbc.update("""
                UPDATE weather_monitors SET state='FAILED',lease_until=last_attempt_at,
                  next_check_at=GREATEST(next_check_at,COALESCE(CAST(? AS TIMESTAMPTZ),next_check_at))
                WHERE trip_id=? AND claim_id=? AND state='RUNNING'
                """,utc(retryAt),claim.trip().getId(),claim.id());
    }

    @Transactional(readOnly=true)
    public WeatherMonitorResponse find(Long user,Long tripId) {
        Trip trip=access.editable(user,tripId);
        return response(trip,row(tripId));
    }

    private WeatherMonitorResponse response(Trip trip,Row row) {
        long tripId=trip.getId();
        boolean enabled=settings.getBool("app.weather.monitor-enabled",false);
        if (row==null) return new WeatherMonitorResponse(tripId,trip.getVersion(),enabled,"NOT_CHECKED",null,null,null,null);
        Instant now=Instant.now();
        boolean current=Objects.equals(row.claimVersion(),trip.getVersion())
                && (trip.getStatus()==TripStatus.READY || trip.getStatus()==TripStatus.ACTIVE)
                && now.isBefore(WeatherMonitorPolicy.departure(trip));
        boolean forecastCurrent=Objects.equals(row.forecastVersion(),trip.getVersion()) && fresh(row.forecastAt(),now,WeatherMonitorPolicy.Cadence.of(settings).intervalHours(),0);
        String state=!current?"STALE":row.state();
        if ("RUNNING".equals(state) && !row.lease().isAfter(now)) state="FAILED";
        if (Set.of("READY","INCOMPLETE").contains(state) && !forecastCurrent) state="STALE";
        WeatherMonitorResponse.Notification notice=null;
        if (current && row.alertId()!=null && Objects.equals(row.alertVersion(),trip.getVersion())) {
            boolean stale=!forecastCurrent || !Objects.equals(row.observed(),row.forecastAt())
                    || Set.of("FAILED","UNAVAILABLE","LIMIT").contains(state);
            notice=new WeatherMonitorResponse.Notification(row.alertId(),row.created(),row.observed(),row.read(),
                    stale,List.of(json.readValue(row.alert(),Risk[].class)));
        }
        return new WeatherMonitorResponse(tripId,trip.getVersion(),enabled,state,row.lastAttempt(),row.next(),row.lastChecked(),notice);
    }

    /** Ограниченный inbox для общего индикатора уведомлений. Не обращается к провайдерам. */
    @Transactional(readOnly=true)
    public List<WeatherMonitorResponse.InboxItem> inbox(Long user,boolean unreadOnly,int limit) {
        record Item(long id,String title) {}
        var items=jdbc.query("""
                SELECT t.id,t.title FROM weather_monitors w JOIN trips t ON t.id=w.trip_id
                JOIN pg_timezone_names z ON z.name=t.city_timezone
                WHERE t.owner_id=? AND t.status IN ('READY','ACTIVE')
                  AND w.alert_id IS NOT NULL AND w.alert_version=t.version AND w.claim_version=t.version
                  AND (NOT ? OR w.alert_read_at IS NULL)
                  AND (clock_timestamp() AT TIME ZONE z.name)<
                    (t.end_date+COALESCE(t.departure_time,TIME '00:00')+
                      CASE WHEN t.departure_time IS NULL THEN interval '1 day' ELSE interval '0' END)
                ORDER BY w.alert_created_at DESC,t.id LIMIT ?
                """,(rs,n)->new Item(rs.getLong(1),rs.getString(2)),user,unreadOnly,Math.min(50,Math.max(1,limit)));
        List<WeatherMonitorResponse.InboxItem> result=new ArrayList<>();
        for (var item:items) {
            var trip=trips.findById(item.id()).orElse(null);
            if (trip==null || !Objects.equals(user,trip.getOwnerId())) continue;
            var state=response(trip,row(item.id()));
            if (state.notification()!=null && (!unreadOnly || state.notification().readAt()==null))
                result.add(new WeatherMonitorResponse.InboxItem(item.id(),item.title(),state.routeVersion(),state.notification()));
        }
        return List.copyOf(result);
    }

    @Transactional
    public void read(Long user,Long tripId,UUID alertId) {
        Trip trip=trips.findByIdForUpdate(tripId).orElseThrow(()->new NotFoundException("Поездка не найдена"));
        access.editable(user,tripId);
        if ((trip.getStatus()!=TripStatus.READY && trip.getStatus()!=TripStatus.ACTIVE)
                || !Instant.now().isBefore(WeatherMonitorPolicy.departure(trip)))
            throw new NotFoundException("Уведомление не найдено");
        if (jdbc.update("""
                UPDATE weather_monitors SET alert_read_at=COALESCE(alert_read_at,clock_timestamp())
                WHERE trip_id=? AND alert_id=? AND alert_version=?
                """,tripId,alertId,trip.getVersion())!=1) throw new NotFoundException("Уведомление не найдено");
    }

    static String signature(List<Risk> risks) {
        // Не включаем момент проверки, порядок выдачи, измеренные значения и флаг неполноты.
        var keys=risks.stream().map(r->r.pointId()+"|"+r.date()+"|"+r.start()+"|"+r.end()+"|"
                        +r.reasons().stream().sorted().toList()).sorted().toList();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(String.join("\n",keys).getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private Row row(long tripId) {
        return jdbc.query("""
                SELECT claim_id,claim_version,state,last_attempt_at,lease_until,next_check_at,last_checked_at,
                  forecast_version,forecast_at,forecast_payload,alert_id,alert_version,alert_signature,alert_payload,
                  alert_created_at,alert_observed_at,alert_read_at
                FROM weather_monitors WHERE trip_id=?
                """,rs->rs.next()?new Row(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3),
                instant(rs,4),instant(rs,5),instant(rs,6),instant(rs,7),rs.getObject(8,Long.class),instant(rs,9),
                rs.getString(10),rs.getObject(11,UUID.class),rs.getObject(12,Long.class),rs.getString(13),rs.getString(14),
                instant(rs,15),instant(rs,16),instant(rs,17)):null,tripId);
    }
    private static Instant instant(ResultSet rs,int i) throws SQLException {
        OffsetDateTime t=rs.getObject(i,OffsetDateTime.class);
        return t==null?null:t.toInstant();
    }
    private static OffsetDateTime utc(Instant time) { return time==null?null:time.atOffset(ZoneOffset.UTC); }
}
