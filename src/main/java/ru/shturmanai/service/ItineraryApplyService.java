package ru.shturmanai.service;

import ru.shturmanai.ai.AiRouteValidator;
import ru.shturmanai.ai.RouteGenerationRequest;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.exception.RouteChangedException;
import ru.shturmanai.ai.CatalogCandidates;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.ai.AiResponseException;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.DayWeatherRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

@Service
public class ItineraryApplyService {

    private static final int MAX_MESSAGE_LENGTH = 2000;

    private final AiGenerationJobRepository jobRepository;
    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final DayWeatherRepository dayWeatherRepository;
    private final AiRouteValidator validator;
    private final BudgetRecalculator budgetRecalculator;
    private final JsonMapper jsonMapper;
    private final AiJobService jobService;
    private final SwitchService switchService;
    private final GroupInterestService groupInterests;

    public ItineraryApplyService(AiGenerationJobRepository jobRepository,
                                TripRepository tripRepository,
                                DayPlanRepository dayPlanRepository,
                                RoutePointRepository routePointRepository,
                                DayWeatherRepository dayWeatherRepository,
                                AiRouteValidator validator,
                                BudgetRecalculator budgetRecalculator,
                                JsonMapper jsonMapper,
                                AiJobService jobService,
                                SwitchService switchService,GroupInterestService groupInterests) {
        this.jobRepository = jobRepository;
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.dayWeatherRepository = dayWeatherRepository;
        this.validator = validator;
        this.budgetRecalculator = budgetRecalculator;
        this.jsonMapper = jsonMapper;
        this.jobService = jobService;
        this.switchService = switchService;
        this.groupInterests=groupInterests;
    }

    public record PreparedRoute(AiRouteValidator.ValidatedRoute route,
                                Map<String, CatalogPlace> candidates, LocalDateTime verifiedAt) {
        public PreparedRoute {
            candidates = Map.copyOf(candidates);
        }
    }

    /** Проверяем серверный план по тому же снимку каталога. Повторный геокодинг не нужен. */
    public PreparedRoute prepare(Long jobId, String rawResponse, RouteGenerationRequest request,
                                 List<CatalogPlace> candidates) {
        jobService.requireCurrent(jobId);
        switchService.requireEnabled(ServiceSwitch.Service.GENERATION);
        var index = CatalogCandidates.index(candidates);
        var route = validator.validateCatalog(rawResponse, request, index);
        return new PreparedRoute(route, index, LocalDateTime.now(ZoneOffset.UTC));
    }

    /**
     * Применяет результат генерации (ТЗ 5.0, ГТ-039, КА-033):
     * итог записывается одной транзакцией при совпадении версии маршрута
     * и действующем статусе поездки. При расхождении задача получает
     * ROUTE_CHANGED, текущий маршрут остаётся без изменений.
     */
    @Transactional
    public void apply(Long jobId, String rawResponse, ru.shturmanai.entity.SelectionMode selectionMode,
                      WeatherForecast weather, PreparedRoute prepared) {
        Long tripId = jobRepository.findTripId(jobId).orElse(null);
        if (tripId == null) return;
        // Порядок блокировок совпадает с claimNext/failExpired: сначала поездка, затем задача.
        Trip trip = tripRepository.findByIdForUpdate(tripId).orElse(null);
        AiGenerationJob job = jobRepository.findByIdForUpdate(jobId).orElse(null);
        if (trip == null || job == null || job.getStatus() != AiJobStatus.RUNNING || !jobService.claimMatches(job)) return;
        if (jobService.executionExpired(job)) { fail(job, trip, "JOB_TIMEOUT: истёк срок исполнения"); return; }

        job.setResponsePayload(rawResponse);
        RouteGenerationRequest request = jsonMapper.readValue(job.getRequestPayload(), RouteGenerationRequest.class).withWeather(weather);
        if (job.getJobType() != ru.shturmanai.entity.JobType.FULL || request.partial() != null)
            throw new AiResponseException("INVALID_JOB_TYPE: полное применение недоступно для частичной задачи");
        job.setRequestPayload(jsonMapper.writeValueAsString(request));
        job.setSelectionMode(selectionMode);

        if (!trip.getStatus().isRouteEditable()) { fail(job, trip, "Статус поездки изменился, маршрут не сохранен"); return; }
        // ГТ-039: версия маршрута на момент применения должна совпадать с зафиксированной
        if (job.getExpectedRouteVersion() != null
                && !job.getExpectedRouteVersion().equals(trip.getVersion())) {
            fail(job, trip, "ROUTE_CHANGED: маршрут изменился во время генерации, результат отклонён");
            return;
        }
        if (!request.startDate().equals(trip.getStartDate()) || !request.endDate().equals(trip.getEndDate())
                || !request.city().equals(trip.getCity()) || !request.constraints().restDays().equals(trip.restDays())) {
            fail(job, trip, "Даты, город или дни отдыха изменились во время генерации, маршрут не сохранен"); return;
        }
        if (!request.regenerate() && dayPlanRepository.existsByTripId(trip.getId())) {
            fail(job, trip, "Маршрут был изменен во время генерации, результат не сохранен"); return;
        }

        AiRouteValidator.ValidatedRoute route = prepared.route();

        // Дополнительная проверка перед удалением текущего маршрута.
        Set<String> seen = new HashSet<>();
        for (var day : route.days()) {
            if(request.constraints().isRestDay(day.date()) && !day.points().isEmpty())
                throw new AiResponseException("INVALID_CATALOG_ROUTE: посещения в день отдыха");
            for (var point : day.points()) {
                if (point.dgisId() == null || !prepared.candidates().containsKey(point.dgisId())
                        || !seen.add(point.dgisId()) || prepared.verifiedAt() == null)
                    throw new AiResponseException("INVALID_CATALOG_ROUTE: отсутствует подтверждение объекта");
            }
        }
        if (seen.isEmpty()) throw new AiResponseException("NO_SCHEDULABLE_PLACES");
        if (!seen.containsAll(request.constraints().requiredIds()))
            throw new AiResponseException("REQUIRED_PLACE_NOT_SCHEDULED");
        var oldPoints = routePointRepository.findByDayPlanTripIdOrderByOrder(trip.getId());
        // Unbuilt dates in a confirmed regeneration keep their actual previous day entities.
        // Never introduce duplicate IDs or retain an old agenda under changed logistics/settings.
        var staleDays=new java.util.LinkedHashMap<java.time.LocalDate,DayPlan>();
        if(request.regenerate()) {
            var emptyDates=route.days().stream().filter(d->d.points().isEmpty() && !request.constraints().isRestDay(d.date()))
                    .map(AiRouteValidator.ValidDay::date).collect(java.util.stream.Collectors.toSet());
            for(var day:dayPlanRepository.findByTripIdOrderByDayNumber(trip.getId()))
                if(emptyDates.contains(day.getDate())) staleDays.put(day.getDate(),day);
        }
        var staleIds=staleDays.values().stream().map(DayPlan::getId).collect(java.util.stream.Collectors.toSet());
        var retainedAgendas=ru.shturmanai.ai.DailyAgenda.read(trip.getDailyAgenda()).stream()
                .filter(d->staleIds.contains(d.dayId())).toList();
        if(!staleIds.isEmpty()) {
            if(oldPoints.stream().anyMatch(p->staleIds.contains(p.getDayPlanId()) && seen.contains(p.getDgisId())))
                throw new RouteChangedException("ROUTE_CHANGED: новый маршрут повторяет место прежнего непостроенного дня");
            if(!java.util.Objects.equals(ru.shturmanai.ai.DailyPlanningSettings.read(trip.getDailyPlanning()),request.constraints().dailyPlanning())
                    || !java.util.Objects.equals(trip.getArrivalTime(),request.constraints().arrivalTime())
                    || !java.util.Objects.equals(trip.getDepartureTime(),request.constraints().departureTime())
                    || !java.util.Objects.equals(ru.shturmanai.ai.TripLogistics.read(trip.getLogistics()),request.constraints().logistics())
                    || request.constraints().dailyPlanning()!=null && retainedAgendas.size()!=staleIds.size())
                throw new RouteChangedException("ROUTE_CHANGED: прежние непостроенные дни нельзя сохранить с изменёнными условиями");
        }
        if (oldPoints.stream().anyMatch(p -> p.isFixedTime() || p.hasBooking() || p.isVisited() || p.isPinned() || p.isManualTransport()
                || p.getSource() == PointSource.USER || p.getSource() == PointSource.EXTERNAL)
                || oldPoints.stream().anyMatch(p -> p.isRequiredPlace() && !seen.contains(p.getDgisId())))
            throw new RouteChangedException("ROUTE_CHANGED: посещённые или обязательные точки должны сохраниться");
        if (!request.constraints().allowRevisit()) {
            var visited = routePointRepository.findVisitedIds(trip.getOwnerId(), seen);
            if (visited.stream().anyMatch(id -> !request.constraints().requiredIds().contains(id)))
                throw new RouteChangedException("ROUTE_CHANGED: место уже отмечено посещённым");
        }

        // Обязательное место сохраняет признак даже при переносе на другой день.
        // Ранее подтверждённая ручная стоимость посещения не теряется.
        Map<String, RoutePoint> protectedPoints = new java.util.HashMap<>();
        for (RoutePoint old : oldPoints) if (old.isRequiredPlace()) protectedPoints.put(old.getDgisId(), old);
        if (trip.hasLogisticsBookings() && !ru.shturmanai.entity.LogisticsBookings.sameSchedule(trip,
                request.constraints().arrivalTime(), request.constraints().departureTime(), request.constraints().logistics()))
            throw new RouteChangedException("ROUTE_CHANGED: логистика защищена бронями");
        trip.setArrivalTime(request.constraints().arrivalTime());
        trip.setDepartureTime(request.constraints().departureTime());
        if (request.preferences() != null) {
            var prefs = request.preferences();
            trip.setPace(prefs.normalizedPace());
            if (prefs.maxDailyWalkingKm() >= 1 && prefs.maxDailyWalkingKm() <= 50)
                trip.setMaxDailyWalkingKm(prefs.maxDailyWalkingKm());
            if (prefs.normalizedPace() == ru.shturmanai.ai.Pace.INDIVIDUAL && prefs.pacePolicy() != null) {
                var policy = prefs.pacePolicy();
                trip.setPaceSettings(new ru.shturmanai.ai.PacePolicy.IndividualSettings(policy.maxPointsPerDay(),
                        policy.bufferMinutes(), policy.maxTransferMinutes()).toJson(jsonMapper));
            }
        }
        if(staleIds.isEmpty()) dayPlanRepository.deleteAllForTrip(trip.getId());
        else dayPlanRepository.deleteAllForTripExcept(trip.getId(),staleIds);
        dayWeatherRepository.deleteAllForTrip(trip.getId());
        saveWeatherSnapshot(trip.getId(), request.weather());

        List<ru.shturmanai.ai.DailyAgenda.Day> agendas=new ArrayList<>(retainedAgendas);
        trip.setDailyPlanning(request.constraints().dailyPlanning()==null?null:request.constraints().dailyPlanning().toJson());
        for (AiRouteValidator.ValidDay validDay : route.days()) {
            if(staleDays.containsKey(validDay.date())) continue;
            DayPlan day = new DayPlan();
            day.setTripId(trip.getId());
            day.setDate(validDay.date());
            day.setDayNumber((int) ChronoUnit.DAYS.between(trip.getStartDate(), validDay.date()) + 1);
            day.setTitle(validDay.title());
            day.setSummary(validDay.summary());
            DayPlan savedDay = dayPlanRepository.save(day);

            List<RoutePoint> points = new ArrayList<>();
            int orderIndex = 1;
            for (AiRouteValidator.ValidPoint validPoint : validDay.points()) {
                RoutePoint point = new RoutePoint();
                point.setDayPlanId(savedDay.getId());
                point.setType(validPoint.type());
                CatalogPlace catalog = prepared.candidates().get(validPoint.dgisId());
                point.setName(catalog.name());
                point.setDescription(validPoint.description());
                point.setAddress(catalog.address());
                point.setExposure(ru.shturmanai.ai.PlaceExposureClassifier.classify(catalog));
                point.setDgisId(catalog.externalId());
                point.setCatalogVerifiedAt(prepared.verifiedAt());
                point.setCostSource(ru.shturmanai.entity.CostSource.ESTIMATE);
                point.setCurrency(trip.getCurrency());
                point.setLatitude(catalog.latitude());
                point.setLongitude(catalog.longitude());
                point.setStartTime(validPoint.start());
                point.setEndTime(validPoint.end());
                point.setDurationMinutes(validPoint.durationMinutes());
                point.setCostEstimate(null);
                point.setRequiredPlace(request.constraints().requiredIds().contains(catalog.externalId()));
                point.setOpeningHoursChecked(
                        ru.shturmanai.integration.catalog.CatalogOpeningHours.known(catalog.openingHours(), validDay.date()));
                point.setOpeningWindows(ru.shturmanai.ai.OpeningWindowSnapshot.capture(catalog.openingHours(),validDay.date()));
                RoutePoint old = protectedPoints.get(catalog.externalId());
                if (old != null && old.getCostSource() == ru.shturmanai.entity.CostSource.MANUAL) {
                    point.setCostEstimate(old.getCostEstimate());
                    point.setCostSource(old.getCostSource());
                    point.setVisitPrice(old.getVisitPrice().copy());
                }
                if (validPoint.transportFromPrevious() != null) {
                    point.setTransportMode(validPoint.transportFromPrevious().mode());
                    point.setTransportMinutes(validPoint.transportFromPrevious().minutes());
                    point.setTransportCost(null);
                    point.setTransportNote(validPoint.transportFromPrevious().note());
                    // Переезд в резервном режиме — оценка по расстоянию (ГТ-052)
                    point.setTransportCostSource(null);
                }
                point.setOrderIndex(orderIndex++);
                point.setSource(selectionMode == ru.shturmanai.entity.SelectionMode.SERVER_RULES
                        ? PointSource.SERVER : PointSource.AI);
                point.setConfidence(validPoint.confidence());
                points.add(point);
            }
            routePointRepository.saveAll(points);
            if(request.constraints().dailyPlanning()!=null) {
                var schedule=ru.shturmanai.ai.DailyAgenda.fromPoints(request,validDay.date(),points);
                if(!schedule.feasible()) throw new AiResponseException("FAMILY_WINDOW_CONFLICT");
                agendas.add(new ru.shturmanai.ai.DailyAgenda.Day(savedDay.getId(),validDay.date(),request.plannerProfile().version(),schedule));
            }
        }
        agendas.sort(java.util.Comparator.comparing(ru.shturmanai.ai.DailyAgenda.Day::date));
        trip.setDailyAgenda(request.constraints().dailyPlanning()==null?null:ru.shturmanai.ai.DailyAgenda.write(agendas));
        // Если срок истёк на сохранении, откатить весь маршрут, а worker отметит задачу FAILED.
        if (jobService.executionExpired(job)) throw new RouteChangedException("JOB_TIMEOUT: истёк срок исполнения");
        // ГТ-038: правка маршрута увеличивает общую версию в той же транзакции
        trip.touchRoute();
        budgetRecalculator.recalculate(trip.getId(), false);
        boolean partial = !route.problems().isEmpty() || !staleDays.isEmpty();
        List<String> warnings = new ArrayList<>(route.warnings());
        staleDays.forEach((date,day)->warnings.add("DATA_STALE: "+date+" — сохранён предыдущий день от "+day.getUpdatedAt()+" UTC"));
        if (jobService.executionExpired(job)) throw new RouteChangedException("JOB_TIMEOUT: истёк срок исполнения");
        jobService.completeResultReservation(job);
        job.setStatus(partial ? AiJobStatus.PARTIAL : AiJobStatus.SUCCEEDED);
        job.setWarnings(jsonMapper.writeValueAsString(warnings));
        job.setErrorMessage(partial ? truncate(String.join("; ", route.problems())) : null);
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));

        if (trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.READY);
    }

    /**
     * Частичный результат строится и применяется под блокировкой версии поездки.
     * Поставщики уже вызваны worker-ом; здесь только ограниченный снимок кандидатов и БД.
     */
    @Transactional
    public void applyPartial(Long jobId, ru.shturmanai.entity.SelectionMode mode, WeatherForecast weather,
                             List<CatalogPlace> candidates) {
        Long tripId = jobRepository.findTripId(jobId).orElse(null);
        if (tripId == null) return;
        Trip trip = tripRepository.findByIdForUpdate(tripId).orElse(null);
        AiGenerationJob job = jobRepository.findByIdForUpdate(jobId).orElse(null);
        if (trip == null || job == null || job.getStatus() != AiJobStatus.RUNNING || !jobService.claimMatches(job)) return;
        switchService.requireEnabled(ServiceSwitch.Service.GENERATION);
        if (jobService.executionExpired(job)) { fail(job, trip, "JOB_TIMEOUT: истёк срок исполнения"); return; }
        if (!trip.getStatus().isRouteEditable()
                || !java.util.Objects.equals(job.getExpectedRouteVersion(), trip.getVersion())) {
            fail(job, trip, "ROUTE_CHANGED: поездка изменилась во время перестроения");
            return;
        }
        RouteGenerationRequest stored=jsonMapper.readValue(job.getRequestPayload(),RouteGenerationRequest.class).withWeather(weather);
        // Для погодного подтверждения точные замены неизменны. Для обычного перестроения
        // голоса перечитываются под блокировкой поездки; версия уже проверена.
        RouteGenerationRequest request=stored.partial()!=null && stored.partial().approvedWeather()==null
                ?stored.withGroupInterests(groupInterests.forPlanning(trip.getOwnerId(),tripId)):stored;
        if (job.getJobType() != ru.shturmanai.entity.JobType.PARTIAL || request.partial() == null
                || request.partial().dayIds().isEmpty() || request.partial().dayIds().size() > 14
                || !java.util.Objects.equals(request.tripId(), tripId)
                || !request.startDate().equals(trip.getStartDate()) || !request.endDate().equals(trip.getEndDate())
                || !request.city().equals(trip.getCity()) || !request.constraints().restDays().equals(trip.restDays()))
            throw new AiResponseException("INVALID_PARTIAL_SCOPE");

        var days = dayPlanRepository.findByTripIdOrderByDayNumber(tripId).stream()
                .filter(d -> request.partial().dayIds().contains(d.getId())).toList();
        if (days.size() != request.partial().dayIds().size())
            throw new RouteChangedException("ROUTE_CHANGED: выбранные дни изменились");

        var approved = request.partial().approvedWeather();
        java.util.Map<Long, ru.shturmanai.ai.ApprovedWeatherRebuild.Replacement> exact = new java.util.HashMap<>();
        if (approved != null) {
            if (!approved.expiresAt().isAfter(java.time.Instant.now()) || approved.replacements().isEmpty())
                throw new AiResponseException("WEATHER_PREVIEW_EXPIRED");
            for (var replacement : approved.replacements()) {
                if (!request.partial().dayIds().contains(replacement.dayId())
                        || exact.putIfAbsent(replacement.pointId(), replacement) != null
                        || ru.shturmanai.ai.PlaceExposureClassifier.classify(replacement.place()) != ru.shturmanai.entity.PlaceExposure.INDOOR)
                    throw new AiResponseException("INVALID_WEATHER_PREVIEW");
            }
            // Игнорируем переданный список: точные кандидаты берём только из принятой задачи.
            candidates = approved.replacements().stream().map(ru.shturmanai.ai.ApprovedWeatherRebuild.Replacement::place).toList();
        }
        var index = CatalogCandidates.index(candidates);
        if (index.isEmpty()) throw new AiResponseException("NO_CANDIDATES");
        Set<String> used = new HashSet<>(routePointRepository.findExistingIds(tripId, index.keySet()));
        used.addAll(routePointRepository.findVisitedIds(trip.getOwnerId(), index.keySet()));
        var planner = new ru.shturmanai.ai.PartialRoutePlanner();
        var rules = new ru.shturmanai.ai.ServerRulesRouteBuilder();
        var now = LocalDateTime.now(java.time.ZoneId.of(trip.getCityTimezone()));
        var verifiedAt = LocalDateTime.now(ZoneOffset.UTC);
        List<String> warnings = new ArrayList<>();
        List<Map<String,Object>> changes = new ArrayList<>();
        int skipped = 0;
        for (DayPlan day : days) {
            var ordered = routePointRepository.findByDayPlanIdOrderByOrderIndex(day.getId());
            var targets = new java.util.HashMap<Long,String>();
            if (approved != null) for (var r : exact.values()) {
                if (r.dayId().equals(day.getId())) targets.put(r.pointId(), r.place().externalId());
            }
            var visits = approved == null
                    ? planner.planDay(request, day.getDate(), ordered, List.copyOf(index.values()), used, now)
                    : planner.planDay(request, day.getDate(), ordered, List.copyOf(index.values()), used, now, targets.keySet(), targets);
            int changedDay = 0;
            for (var visit : visits) {
                RoutePoint point = visit.original();
                CatalogPlace place = visit.replacement();
                if (place != null) {
                    if (approved != null) {
                        var expected = exact.get(point.getId());
                        if (expected == null || !expected.dayId().equals(day.getId())
                                || !expected.previousDgisId().equals(point.getDgisId())
                                || !expected.place().externalId().equals(place.externalId())
                                || !expected.start().equals(visit.start()) || !expected.end().equals(visit.end())
                                || !ru.shturmanai.integration.catalog.CatalogOpeningHours.known(place.openingHours(), day.getDate()))
                            throw new RouteChangedException("ROUTE_CHANGED: подтверждённая замена больше недоступна");
                    }
                    changes.add(Map.of("dayId", day.getId(), "pointId", point.getId(),
                            "oldDgisId", point.getDgisId(), "newDgisId", place.externalId()));
                    point.setExposure(ru.shturmanai.ai.PlaceExposureClassifier.classify(place));
                    point.setDgisId(place.externalId());
                    point.setCatalogVerifiedAt(verifiedAt);
                    point.setName(place.name());
                    point.setAddress(place.address());
                    point.setLatitude(place.latitude());
                    point.setLongitude(place.longitude());
                    point.setType(ru.shturmanai.entity.PointType.valueOf(rules.typeOf(place)));
                    point.setDescription(rules.explanation(request,place,mode));
                    point.setEndTime(visit.end());
                    point.setDurationMinutes((int) java.time.Duration.between(visit.start(), visit.end()).toMinutes());
                    point.setSource(mode == ru.shturmanai.entity.SelectionMode.AI ? PointSource.AI : PointSource.SERVER);
                    point.setConfidence(null);
                    point.setCostEstimate(null);
                    point.setCostSource(ru.shturmanai.entity.CostSource.ESTIMATE);
                    point.setOpeningHoursChecked(ru.shturmanai.integration.catalog.CatalogOpeningHours.known(place.openingHours(), day.getDate()));
                    point.setOpeningWindows(ru.shturmanai.ai.OpeningWindowSnapshot.capture(place.openingHours(),day.getDate()));
                    if (!point.isOpeningHoursChecked())
                        warnings.add("OPENING_HOURS_UNKNOWN: " + day.getDate() + ", " + place.externalId());
                    changedDay++;
                }
                if (visit.transportChanged()) {
                    point.setTransportMode(ru.shturmanai.ai.TransportMode.valueOf(visit.mode()));
                    point.setTransportMinutes(visit.minutes());
                    point.setTransportNote("оценка по расстоянию (ESTIMATE)");
                    point.setTransportCost(null);
                    point.setTransportCostSource(null);
                }
            }
            if(changedDay>0 && request.constraints().dailyPlanning()!=null)
                DailyPlanningService.requireUnchanged(trip,day,ordered,request);
            if (changedDay == 0) {
                skipped++;
                warnings.add("DAY_UNCHANGED: " + day.getDate() + " — нет безопасной замены");
            } else if (changedDay < ordered.size()) {
                warnings.add("DAY_PARTIALLY_REBUILT: " + day.getDate() + " — заменено " + changedDay + " из " + ordered.size());
            }
        }
        if (approved != null && (changes.size() != exact.size() || !approved.expiresAt().isAfter(java.time.Instant.now())))
            throw new RouteChangedException("ROUTE_CHANGED: не все подтверждённые замены остаются допустимыми");
        if (changes.isEmpty()) throw new AiResponseException("NO_SAFE_REPLACEMENT: прежний маршрут сохранён");
        if (jobService.executionExpired(job)) throw new RouteChangedException("JOB_TIMEOUT: истёк срок исполнения");
        // DayPlan, расходы и погодные снимки не удаляются, точки остаются привязаны к прежним ID.
        routePointRepository.flush();
        trip.touchRoute();
        budgetRecalculator.recalculate(tripId, false);
        if (jobService.executionExpired(job)) throw new RouteChangedException("JOB_TIMEOUT: истёк срок исполнения");
        if (approved != null && !approved.expiresAt().isAfter(java.time.Instant.now()))
            throw new RouteChangedException("WEATHER_PREVIEW_EXPIRED: требуется свежий прогноз");
        warnings.add("PARTIAL_REBUILD: изменено мест — " + changes.size());
        warnings.add("COST_UNKNOWN: цены новых посещений и переездов не подтверждены");
        warnings.add("TIME_ESTIMATED: новые переезды рассчитаны по расстоянию");
        if (approved != null) warnings.add("WEATHER_REBUILD: применён подтверждённый снимок без повторных вызовов");
        else if (mode == ru.shturmanai.entity.SelectionMode.SERVER_RULES) warnings.add("AI_FALLBACK: серверный отбор");
        job.setRequestPayload(jsonMapper.writeValueAsString(request));
        job.setResponsePayload(jsonMapper.writeValueAsString(Map.of("changes", changes)));
        job.setSelectionMode(mode);
        job.setWarnings(jsonMapper.writeValueAsString(warnings));
        job.setStatus(skipped > 0 ? AiJobStatus.PARTIAL : AiJobStatus.SUCCEEDED);
        job.setLeaseExpiresAt(null);job.setNextAttemptAt(null);
        job.setErrorMessage(skipped > 0 ? "Не все выбранные дни получили безопасные замены" : null);
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
    }

    private void saveWeatherSnapshot(Long tripId, WeatherForecast weather) {
        if (weather == null || weather.days() == null || weather.days().isEmpty()) return;
        List<DayWeather> records = new ArrayList<>();
        for (WeatherForecast.DayForecast day : weather.days()) {
            DayWeather entity = new DayWeather();
            entity.setTripId(tripId);
            entity.setDate(day.date());
            entity.setTemperatureMin(day.temperatureMin());
            entity.setTemperatureMax(day.temperatureMax());
            entity.setPrecipitationMm(day.precipitationMm());
            entity.setPrecipitationProb(day.precipitationProb());
            entity.setWindSpeedMax(day.windSpeedMax());
            entity.setWeatherCode(day.weatherCode());
            entity.setDescription(day.description());
            entity.setSource(weather.city() == null ? "UNKNOWN" : weather.city().toUpperCase(Locale.ROOT));
            records.add(entity);
        }
        dayWeatherRepository.saveAll(records);
    }

    private void fail(AiGenerationJob job, Trip trip, String message) {
        jobService.releaseResultReservation(job);
        job.setStatus(AiJobStatus.FAILED);
        job.setLeaseExpiresAt(null);job.setNextAttemptAt(null);
        job.setErrorMessage(truncate(message));
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
        if (job.getJobType() == ru.shturmanai.entity.JobType.FULL && trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.DRAFT);
    }

    private String truncate(String message) {
        return message.length() > MAX_MESSAGE_LENGTH ? message.substring(0, MAX_MESSAGE_LENGTH) : message;
    }
}