package ru.shturmanai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.shturmanai.ai.*;
import ru.shturmanai.dto.request.PartialRebuildRequest;
import ru.shturmanai.dto.request.WeatherRebuildRequest;
import ru.shturmanai.dto.response.GenerateJobResponse;
import ru.shturmanai.dto.response.WeatherRebuildPreviewResponse;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.integration.catalog.*;
import ru.shturmanai.integration.weather.*;
import ru.shturmanai.service.auth.AccountRiskService;
import ru.shturmanai.service.provider.ProviderCallContext;
import tools.jackson.databind.json.JsonMapper;

import java.time.*;
import java.util.*;

/** Предварительная оценка без мутации маршрута. Только явно подтверждённый снимок попадёт в очередь. */
@Service
public class WeatherRebuildService {
    private final WeatherPreviewStore store;
    private final TripService trips;
    private final WeatherClient weather;
    private final DgisCatalogClient catalog;
    private final AccountRiskService risks;
    private final IdempotencyService idem;
    private final SwitchService switches;
    private final SettingsService settings;
    private final QueueGuard queue;
    private final AiJobService jobs;
    private final JsonMapper json;
    private final PlannerProfileService profiles;
    private final double radius;
    private final ServerRulesRouteBuilder rules = new ServerRulesRouteBuilder();

    public WeatherRebuildService(WeatherPreviewStore store, TripService trips, WeatherClient weather,
                                 DgisCatalogClient catalog, AccountRiskService risks, IdempotencyService idem,
                                 SwitchService switches, SettingsService settings, QueueGuard queue, AiJobService jobs,
                                 JsonMapper json, @Value("${app.generation.candidate-radius-km:25}") double radius, PlannerProfileService profiles) {
        this.store=store; this.trips=trips; this.weather=weather; this.catalog=catalog; this.risks=risks;
        this.idem=idem; this.switches=switches; this.settings=settings; this.queue=queue; this.jobs=jobs; this.json=json;
        this.profiles=profiles;
        this.radius=Double.isFinite(radius) ? Math.max(1,Math.min(50,radius)) : 25;
    }

    public WeatherRebuildPreviewResponse find(Long user, Long tripId) {
        return store.find(user, tripId).response();
    }

    public WeatherRebuildPreviewResponse preview(Long user, Long tripId, WeatherRebuildRequest request, String key) {
        trips.requireOwner(user, tripId);
        risks.requireEligible(user);
        return idem.executeExternal(user,"POST:/trips/weather-rebuild/preview",key,
                new IdempotencyService.TargetRequest(tripId,request),WeatherRebuildPreviewResponse.class, mark -> {
                    var claim=store.claim(user,tripId,request.expectedRouteVersion());
                    if (claim.cached()!=null) return claim.cached().response();
                    try {
                        mark.run(); // claim уже списал погодную попытку; сохраняем ключ при любом последующем сбое
                        var result=new ProviderCallContext(user,null).call(() -> build(claim,user));
                        store.complete(user,tripId,claim,result);
                        return result.response();
                    } catch (RuntimeException e) {
                        try { store.fail(tripId,claim.id()); } catch (RuntimeException failure) { e.addSuppressed(failure); }
                        throw e;
                    }
                }).value();
    }

    public GenerateJobResponse confirm(Long user, Long tripId, UUID id, WeatherRebuildRequest request, String key) {
        trips.requireOwner(user,tripId);
        risks.requireEligible(user);
        return idem.execute(user,"POST:/trips/weather-rebuild/confirm",key,
                new IdempotencyService.TargetRequest(tripId,Map.of("previewId",id,"request",request)),
                GenerateJobResponse.class,202,() -> {
                    switches.requireEnabled(ServiceSwitch.Service.GENERATION);
                    // Порядок блокировок совпадает с обычным приёмом задачи: очередь, поездка.
                    queue.checkCapacity();
                    var payload=store.requireReady(user,tripId,request.expectedRouteVersion(),id);
                    if (payload.replacements().isEmpty()) throw new ConflictException("Нет допустимых замен для подтверждения");
                    var dayIds=payload.replacements().stream().map(ApprovedWeatherRebuild.Replacement::dayId).distinct().toList();
                    var job=jobs.createPartialPending(user,tripId,new PartialRebuildRequest(request.expectedRouteVersion(),dayIds));
                    var generation=json.readValue(job.getRequestPayload(),RouteGenerationRequest.class);
                    var approved=new ApprovedWeatherRebuild(id,payload.response().expiresAt(),payload.replacements());
                    var snapshot=payload.plannerProfile()==null?PlannerProfile.DEFAULT:payload.plannerProfile();
                    job.setPlannerProfileVersion(payload.plannerProfile()==null?null:snapshot.version());
                    job.setRequestPayload(json.writeValueAsString(generation.withPlannerProfile(snapshot).withPartial(
                            new RouteGenerationRequest.PartialScope(dayIds,approved))));
                    store.markConfirmed(tripId,id,job.getId());
                    return GenerateJobResponse.from(job,jobs.warningsOf(job));
                }).value();
    }

    private WeatherPreviewStore.Payload build(WeatherPreviewStore.Claim claim, Long user) {
        Trip trip=claim.trip();
        var profile=profiles.current();
        var now=LocalDateTime.now(ZoneId.of(trip.getCityTimezone()));
        store.requireCurrent(user,trip.getId(),claim);
        switches.requireEnabled(ServiceSwitch.Service.WEATHER);
        Instant forecastAt=claim.forecastCache()==null?Instant.now():claim.forecastCache().at();
        WeatherForecast forecast=claim.forecastCache()==null
                ?weather.getLocalForecast(trip.getCityLatitude(),trip.getCityLongitude(),
                    trip.getStartDate(),trip.getEndDate(),trip.getCityTimezone())
                :claim.forecastCache().forecast();
        var policy=WeatherMonitorPolicy.thresholds(settings);
        var assessment=WeatherMonitorPolicy.assess(trip,claim.days(),forecast,policy,Instant.now());
        var reports=assessment.risks();
        List<String> warnings=new ArrayList<>();
        Map<Long,Set<Long>> targets=new LinkedHashMap<>();
        if (!assessment.available()) warnings.add("FORECAST_UNAVAILABLE: почасовой прогноз недоступен, маршрут не меняется");
        else for (var report:reports) {
            if (!report.reasons().isEmpty() && !report.protectedPoint()
                    && ("OUTDOOR".equals(report.exposure()) || "MIXED".equals(report.exposure())))
                targets.computeIfAbsent(report.dayId(),x->new LinkedHashSet<>()).add(report.pointId());
        }
        List<ApprovedWeatherRebuild.Replacement> replacements=new ArrayList<>();
        List<WeatherRebuildPreviewResponse.Alternative> alternatives=new ArrayList<>();
        if (!targets.isEmpty()) {
            switches.requireEnabled(ServiceSwitch.Service.PLACES);
            var candidates=new LinkedHashMap<String,CatalogPlace>();
            // Максимум два поиска на снимок. Только рубрики известных закрытых помещений.
            for (String phrase:List.of("музеи","выставочные залы")) {
                store.requireCurrent(user,trip.getId(),claim);
                risks.requireEligible(user);
                switches.requireEnabled(ServiceSwitch.Service.PLACES);
                for (var source:catalog.search(phrase,trip.getCityLatitude(),trip.getCityLongitude())) {
                    var p=CatalogCandidates.normalize(source);
                    if (p!=null && PlaceExposureClassifier.classify(p)==PlaceExposure.INDOOR
                            && rules.haversineKm(trip.getCityLatitude(),trip.getCityLongitude(),p.latitude(),p.longitude())<=radius)
                        candidates.putIfAbsent(p.externalId(),p);
                    if (candidates.size()>=CatalogCandidates.MAX_CANDIDATES) break;
                }
                if (candidates.size()>=CatalogCandidates.MAX_CANDIDATES) break;
            }
            Set<String> used=new HashSet<>(jobs.existingCatalogIds(trip.getId(),candidates.keySet()));
            used.addAll(jobs.visitedIds(user,candidates.keySet()));
            var pace=trip.getPace()==null?Pace.MODERATE:trip.getPace();
            var request=new RouteGenerationRequest(trip.getId(),trip.getCity(),trip.getCityLatitude(),trip.getCityLongitude(),
                    trip.getCityTimezone(),trip.getStartDate(),trip.getEndDate(),trip.getBudget(),trip.getPeopleCount(),
                    trip.getAdultsCount(),trip.getChildrenCount(),trip.getCurrency(),trip.getInterests(),
                    new RoutePreferences(pace,trip.getChildrenCount()>0,trip.getMaxDailyWalkingKm(),trip.getTransportPreference(),
                            PacePolicy.of(pace,trip.getPaceSettings(),json)),true,null,
                    new PlanningConstraints(trip.getArrivalTime(),trip.getDepartureTime(),List.of(),false,TripLogistics.read(trip.getLogistics()),DailyPlanningSettings.read(trip.getDailyPlanning()),trip.restDays()))
                    .withPlannerProfile(profile);
            var planner=new PartialRoutePlanner();
            for (var day:claim.days()) {
                var affected=targets.get(day.id());
                if (affected==null) continue;
                var indoor=candidates.values().stream().filter(p -> CatalogOpeningHours.known(p.openingHours(),day.date())).toList();
                var visits=planner.planDay(request,day.date(),day.points(),indoor,used,now,affected,Map.of());
                for (var visit:visits) if (visit.replacement()!=null) {
                    var place=visit.replacement();
                    var old=visit.original();
                    replacements.add(new ApprovedWeatherRebuild.Replacement(day.id(),old.getId(),old.getDgisId(),place,visit.start(),visit.end()));
                    alternatives.add(new WeatherRebuildPreviewResponse.Alternative(day.id(),old.getId(),old.getName(),place.externalId(),
                            place.name(),place.address(),visit.start(),visit.end()));
                }
            }
            if (replacements.size()<targets.values().stream().mapToInt(Set::size).sum())
                warnings.add("NO_SAFE_REPLACEMENT: часть посещений не имеет допустимой альтернативы");
        }
        if (reports.stream().anyMatch(r -> "UNKNOWN".equals(r.exposure())))
            warnings.add("EXPOSURE_UNKNOWN: укажи тип посещения; автоматическая замена не предлагается");
        if (reports.stream().anyMatch(WeatherRebuildPreviewResponse.Risk::incompleteForecast))
            warnings.add("FORECAST_INCOMPLETE: часть часов без данных");
        warnings.add("Пороговые правила оценивают комфорт посещения, не безопасность дороги; цены альтернатив не подтверждены");
        var response=new WeatherRebuildPreviewResponse(claim.id(),trip.getId(),trip.getVersion(),claim.claimedAt(),
                claim.expiresAt(),assessment.available(),List.copyOf(reports),List.copyOf(alternatives),List.copyOf(warnings));
        return new WeatherPreviewStore.Payload(response,List.copyOf(replacements),forecast,policy,forecastAt,profile);
    }

}
