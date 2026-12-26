package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.ApprovedWeatherRebuild;
import ru.shturmanai.dto.response.WeatherRebuildPreviewResponse;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.*;
import ru.shturmanai.service.quota.*;
import tools.jackson.databind.json.JsonMapper;

import java.time.*;
import java.util.*;

/** Храним право на внешнюю попытку отдельно от длительного HTTP-запроса. */
@Service
public class WeatherPreviewStore {
    private final JdbcTemplate jdbc;
    private final TripRepository trips;
    private final TripService tripService;
    private final DayPlanRepository days;
    private final RoutePointRepository points;
    private final QuotaService quotas;
    private final SwitchService switches;
    private final SettingsService settings;
    private final JsonMapper json;
    private final WeatherMonitorStore monitor;

    public WeatherPreviewStore(JdbcTemplate jdbc, TripRepository trips, TripService tripService,
                               DayPlanRepository days, RoutePointRepository points, QuotaService quotas,
                               SwitchService switches, SettingsService settings, JsonMapper json, WeatherMonitorStore monitor) {
        this.jdbc=jdbc; this.trips=trips; this.tripService=tripService; this.days=days;
        this.points=points; this.quotas=quotas; this.switches=switches; this.settings=settings; this.json=json; this.monitor=monitor;
    }

    public record Payload(WeatherRebuildPreviewResponse response, List<ApprovedWeatherRebuild.Replacement> replacements,
                          ru.shturmanai.integration.weather.WeatherForecast forecast,
                          ru.shturmanai.ai.WeatherRiskEvaluator.Thresholds thresholds, Instant forecastAt,
                          ru.shturmanai.ai.PlannerProfile plannerProfile) {
        public Payload(WeatherRebuildPreviewResponse response,List<ApprovedWeatherRebuild.Replacement> replacements,
                       ru.shturmanai.integration.weather.WeatherForecast forecast,
                       ru.shturmanai.ai.WeatherRiskEvaluator.Thresholds thresholds,Instant forecastAt) {
            this(response,replacements,forecast,thresholds,forecastAt,null);
        }
    }
    public record DaySlots(Long id, LocalDate date, List<RoutePoint> points) {}
    public record Claim(UUID id, Instant claimedAt, Instant expiresAt, Trip trip, List<DaySlots> days, Payload cached, WeatherMonitorStore.CachedForecast forecastCache) {}
    private record Row(UUID id, long version, String state, Instant claimedAt, Instant expiresAt, String payload) {}

    /** Лок на поездке сериализует претензии к снимку даже с разными ключами, включая несколько экземпляров. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Claim claim(Long user, Long tripId, Long version) {
        Trip trip = lockOwner(user, tripId, version);
        Instant now = Instant.now();
        Row existing = row(tripId);
        if (existing != null) {
            if (existing.version() == trip.getVersion() && existing.expiresAt().isAfter(now)
                    && "READY".equals(existing.state())) {
                return new Claim(existing.id(), existing.claimedAt(), existing.expiresAt(), trip, List.of(),
                        json.readValue(existing.payload(), Payload.class),null);
            }
            if (("CHECKING".equals(existing.state()) || "FAILED".equals(existing.state())) && existing.expiresAt().isAfter(now)
                    || existing.claimedAt().plusSeconds(600).isAfter(now)
                    || ("CONFIRMED".equals(existing.state()) && existing.version() == trip.getVersion() && existing.expiresAt().isAfter(now)))
                throw new ConflictException("Проверка погоды уже выполняется или ещё действует интервал между проверками");
        }
        LocalDate today = LocalDate.now(ZoneId.of(trip.getCityTimezone()));
        var all = days.findByTripIdOrderByDayNumber(tripId).stream()
                .filter(d -> !d.getDate().isBefore(today) && !d.getDate().isBefore(trip.getStartDate())
                        && !d.getDate().isAfter(trip.getEndDate())).toList();
        if (all.isEmpty()) throw new ConflictException("Нет предстоящих дней маршрута");
        switches.requireEnabled(ServiceSwitch.Service.WEATHER);
        var forecastCache=monitor.forManual(trip,now);
        // Одна принятая проверка расходует существующую квоту погодных советов.
        quotas.consume(user, QuotaType.WEATHER_ADVICE);
        UUID id = UUID.randomUUID();
        int minutes = Math.max(10, Math.min(360, settings.getInt("app.weather.preview-valid-minutes", 360)));
        Instant validUntil = now.plusSeconds(minutes * 60L);
        if (forecastCache!=null && forecastCache.at().plusSeconds(21600).isBefore(validUntil))
            validUntil=forecastCache.at().plusSeconds(21600);
        jdbc.update("""
                INSERT INTO weather_rebuild_previews(trip_id,preview_id,route_version,state,claimed_at,expires_at)
                VALUES (?,?,?,'CHECKING',?,?)
                ON CONFLICT(trip_id) DO UPDATE SET preview_id=excluded.preview_id,route_version=excluded.route_version,
                  state='CHECKING',claimed_at=excluded.claimed_at,expires_at=excluded.expires_at,payload=NULL,job_id=NULL
                """, tripId, id, version, utc(now), utc(now.plusSeconds(600)));
        List<DaySlots> slots = all.stream().map(d -> new DaySlots(d.getId(), d.getDate(),
                List.copyOf(points.findByDayPlanIdOrderByOrderIndex(d.getId())))).toList();
        return new Claim(id, now, validUntil, trip, slots, null, forecastCache);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void requireCurrent(Long user, Long tripId, Claim claim) {
        Trip trip = tripService.getOwnedEditable(user,tripId);
        CatalogPointService.checkVersion(trip,claim.trip().getVersion());
        Row current = row(tripId);
        if (current == null || !current.id().equals(claim.id()) || !"CHECKING".equals(current.state())
                || !current.expiresAt().isAfter(Instant.now())) throw new RouteChangedException("Проверка погоды устарела");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void complete(Long user, Long tripId, Claim claim, Payload payload) {
        lockOwner(user, tripId, claim.trip().getVersion());
        var row = row(tripId);
        if (row == null || !row.id().equals(claim.id()) || !"CHECKING".equals(row.state())
                || !row.expiresAt().isAfter(Instant.now()) || !claim.expiresAt().isAfter(Instant.now()))
            throw new RouteChangedException("Проверка погоды устарела");
        jdbc.update("UPDATE weather_rebuild_previews SET state='READY',payload=?,expires_at=? WHERE trip_id=? AND preview_id=?",
                json.writeValueAsString(payload), utc(claim.expiresAt()), tripId, claim.id());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(Long tripId, UUID id) {
        jdbc.update("""
                UPDATE weather_rebuild_previews SET state='FAILED'
                WHERE trip_id=? AND preview_id=? AND state='CHECKING'
                """, tripId, id);
    }

    @Transactional(readOnly = true)
    public Payload find(Long user, Long tripId) {
        Trip trip = tripService.getOwned(user, tripId);
        if (!user.equals(trip.getOwnerId())) throw new ForbiddenException("Только владелец");
        Row row = row(tripId);
        if (row == null || !"READY".equals(row.state()) || !row.expiresAt().isAfter(Instant.now())
                || row.version() != trip.getVersion()) throw new NotFoundException("Нет актуального предложения");
        return json.readValue(row.payload(), Payload.class);
    }

    /** Вызывается после общей блокировки очереди, в транзакции приёма подтверждения. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Payload requireReady(Long user, Long tripId, Long version, UUID id) {
        Trip trip = lockOwner(user, tripId, version);
        Row row = row(tripId);
        if (row == null || !row.id().equals(id) || row.version() != trip.getVersion()
                || !"READY".equals(row.state()) || !row.expiresAt().isAfter(Instant.now()))
            throw new RouteChangedException("Предложение устарело или уже подтверждено");
        return json.readValue(row.payload(), Payload.class);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markConfirmed(Long tripId, UUID id, Long jobId) {
        if (jdbc.update("""
                UPDATE weather_rebuild_previews SET state='CONFIRMED',job_id=?
                WHERE trip_id=? AND preview_id=? AND state='READY' AND expires_at>clock_timestamp()
                """, jobId, tripId, id) != 1) throw new RouteChangedException("Предложение устарело");
    }

    private Trip lockOwner(Long user, Long tripId, Long version) {
        Trip trip = trips.findByIdForUpdate(tripId).orElseThrow(() -> new NotFoundException("Поездка не найдена"));
        tripService.getOwnedEditable(user, tripId);
        if (!user.equals(trip.getOwnerId())) throw new ForbiddenException("Только владелец");
        CatalogPointService.checkVersion(trip, version);
        return trip;
    }

    private Row row(Long tripId) {
        return jdbc.query("""
                SELECT preview_id,route_version,state,claimed_at,expires_at,payload
                FROM weather_rebuild_previews WHERE trip_id=?
                """, rs -> rs.next() ? new Row(rs.getObject(1,UUID.class), rs.getLong(2), rs.getString(3),
                rs.getObject(4,OffsetDateTime.class).toInstant(), rs.getObject(5,OffsetDateTime.class).toInstant(),
                rs.getString(6)) : null, tripId);
    }
    private static OffsetDateTime utc(Instant time) { return time.atOffset(ZoneOffset.UTC); }
}
