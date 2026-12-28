package ru.shturmanai.ai;

import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.service.provider.ProviderCallContext;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.AccountAccessException;
import ru.shturmanai.exception.ProviderBudgetException;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.catalog.DgisCatalogClient;
import ru.shturmanai.service.AiJobService;
import ru.shturmanai.service.ItineraryApplyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.entity.ServiceSwitch;

/**
 * Обработка задачи генерации (ТЗ 5.0, ФТ-020…033, ГТ-065).
 *
 * Основной режим: ИИ выбирает места, сервер планирует (ФТ-022).
 * Резервный режим SERVER_RULES (ГТ-065, КА-060): если ИИ недоступен, отключён
 * выключателем или вернул ошибку, сервер выполняет отбор самостоятельно по
 * правилам 0.4/ГТ-048 и передаёт тот же планировщик и валидатор. Результат
 * получает предупреждение AI_FALLBACK и режим SERVER_RULES.
 */
@Component
public class AiJobRunner {

    private static final Logger log = LoggerFactory.getLogger(AiJobRunner.class);

    private final AiJobService jobService;
    private final ItineraryApplyService applyService;
    private final AiClient aiClient;
    private final WeatherClient weatherClient;
    private final DgisCatalogClient catalogClient;
    private final ServerRulesRouteBuilder serverRulesBuilder;
    private final ru.shturmanai.service.SwitchService switchService;
    private final boolean fallbackEnabled;
    private final JsonMapper jsonMapper;
    private final double candidateRadiusKm;
    private final ru.shturmanai.service.TravelerProfileService travelerProfiles;
    private final ru.shturmanai.service.GroupInterestService groupInterests;

    public AiJobRunner(AiJobService jobService,
                       ItineraryApplyService applyService,
                       AiClient aiClient,
                       WeatherClient weatherClient,
                       DgisCatalogClient catalogClient,
                       ServerRulesRouteBuilder serverRulesBuilder,
                       ru.shturmanai.service.SwitchService switchService,
                       @Value("${app.generation.server-rules-fallback:true}") boolean fallbackEnabled,
                       JsonMapper jsonMapper,
                       @Value("${app.generation.candidate-radius-km:25}") double candidateRadiusKm, ru.shturmanai.service.TravelerProfileService travelerProfiles,
                       ru.shturmanai.service.GroupInterestService groupInterests) {
        this.jobService = jobService;
        this.applyService = applyService;
        this.aiClient = aiClient;
        this.weatherClient = weatherClient;
        this.catalogClient = catalogClient;
        this.serverRulesBuilder = serverRulesBuilder;
        this.switchService = switchService;
        this.fallbackEnabled = fallbackEnabled;
        this.jsonMapper = jsonMapper;
        this.travelerProfiles=travelerProfiles;
        this.groupInterests=groupInterests;
        this.candidateRadiusKm = Double.isFinite(candidateRadiusKm) ? Math.max(1, Math.min(50, candidateRadiusKm)) : 25;
    }

    @Async("aiTaskExecutor")
    public void runNext() {
        if (!switchService.isEnabled(ServiceSwitch.Service.GENERATION)) return;
        var claim = jobService.claimNext().orElse(null);
        if (claim == null) return;
        new ProviderCallContext(claim.userId(), claim.id()).run(() -> processClaim(claim));
    }

    private void processClaim(AiJobService.ClaimedJob claim) {
        Long jobId = claim.id();
        String raw = null;
        try {
            checkCurrent(jobId);
            RouteGenerationRequest request = jsonMapper.readValue(claim.payload(), RouteGenerationRequest.class);
            if (request.partial() != null && request.partial().approvedWeather() != null) {
                var approved = request.partial().approvedWeather();
                if (!approved.expiresAt().isAfter(java.time.Instant.now()))
                    throw new AiResponseException("WEATHER_PREVIEW_EXPIRED: требуется свежий прогноз");
                // Подтверждение использует только сохранённый снимок, не вызывает ни одного поставщика.
                applyService.applyPartial(jobId, SelectionMode.SERVER_RULES, null,
                        approved.replacements().stream().map(ApprovedWeatherRebuild.Replacement::place).toList());
                return;
            }
            if (!fallbackEnabled) switchService.requireEnabled(ServiceSwitch.Service.AI);
            request=request.withGroupInterests(groupInterests.forPlanning(claim.userId(),request.tripId()));
            checkCurrent(jobId);
            List<CatalogPlace> candidates = findCandidates(jobId, claim.userId(), request);
            request = request.withWeather(fetchWeather(request));
            checkCurrent(jobId);
            SelectionMode mode = SelectionMode.AI;
            List<CatalogPlace> selected;
            try {
                switchService.requireEnabled(ServiceSwitch.Service.AI);
                // Читается заново после поиска/погоды; отзыв согласия в очереди исключает передачу профиля.
                var profile=Boolean.TRUE.equals(request.useTravelerProfile())?travelerProfiles.forAi(claim.userId(),request.tripId(),true):
                        java.util.Optional.<TravelerPreferences>empty();
                var result=profile.isPresent()?aiClient.generateRoute(request,candidates,profile.get().routeHints(request.interests())):
                        aiClient.generateRoute(request,candidates);
                selected = CatalogCandidates.select(result.rawResponse(), candidates, jsonMapper);
                // Обязательные объекты не зависят от выбора модели.
                Map<String, CatalogPlace> merged = new LinkedHashMap<>();
                for (CatalogPlace p : candidates) if (request.constraints().requiredIds().contains(p.externalId()))
                    merged.put(p.externalId(), p);
                for (CatalogPlace p : selected) merged.putIfAbsent(p.externalId(), p);
                if(wantsVenue(request)) for(CatalogPlace p:candidates) {
                    if("FOOD".equals(serverRulesBuilder.typeOf(p))) merged.putIfAbsent(p.externalId(),p);
                }
                selected = List.copyOf(merged.values());
            } catch (AccountAccessException | ProviderBudgetException e) {
                // Отказ политики доступа или бюджета не обходится резервным режимом.
                throw e;
            } catch (ExternalServiceException | AiResponseException e) {
                if (!fallbackEnabled) throw e;
                log.warn("Задача {}: ошибка отбора ИИ, используется SERVER_RULES", jobId);
                checkCurrent(jobId);
                selected = candidates;
                mode = SelectionMode.SERVER_RULES;
            }

            checkCurrent(jobId);
            if (request.partial() != null) {
                try {
                    applyService.applyPartial(jobId, mode, request.weather(), selected);
                } catch (AiResponseException e) {
                    if (!fallbackEnabled || mode != SelectionMode.AI) throw e;
                    checkCurrent(jobId);
                    applyService.applyPartial(jobId, SelectionMode.SERVER_RULES, request.weather(), candidates);
                }
                return;
            }
            ItineraryApplyService.PreparedRoute prepared;
            try {
                raw = serverRulesBuilder.build(request, selected, mode);
                prepared = applyService.prepare(jobId, raw, request, selected);
            } catch (AiResponseException e) {
                if (!fallbackEnabled || mode != SelectionMode.AI) throw e;
                // Допустимые ID, но выбранный набор не укладывается в расписание.
                // Пробуем весь уже оплаченный снимок без повторных внешних вызовов.
                mode = SelectionMode.SERVER_RULES;
                checkCurrent(jobId);
                raw = serverRulesBuilder.build(request, candidates, mode);
                prepared = applyService.prepare(jobId, raw, request, candidates);
            }
            checkCurrent(jobId);
            applyService.apply(jobId, raw, mode, request.weather(), prepared);
            log.info("Задача генерации {} обработана в режиме {}", jobId, mode);
        } catch (AiResponseException e) {
            jobService.fail(jobId, e.getMessage(), raw);
        } catch (ru.shturmanai.exception.RouteChangedException e) {
            log.warn("Задача генерации {}: {}", jobId, e.getClass().getSimpleName());
            jobService.fail(jobId, e.getMessage());
        } catch (ExternalServiceException e) {
            log.warn("Задача генерации {}: внешний сервис недоступен", jobId);
            jobService.fail(jobId, e.getMessage());
        } catch (Exception e) {
            log.error("Задача генерации {} завершилась ошибкой: {}", jobId, e.getClass().getSimpleName());
            jobService.fail(jobId, "Внутренняя ошибка генерации маршрута", raw);
        }
    }

    /** Не более шести поисков, без повторов; ошибка источника прекращает поиск. */
    private List<CatalogPlace> findCandidates(Long jobId, Long ownerId, RouteGenerationRequest request) {
        switchService.requireEnabled(ServiceSwitch.Service.PLACES);
        Map<String, CatalogPlace> candidates = new LinkedHashMap<>();
        for (String interest : queryPhrases(request)) {
            checkCurrent(jobId);
            switchService.requireEnabled(ServiceSwitch.Service.PLACES);
            for (CatalogPlace source : catalogClient.search(interest, request.latitude(), request.longitude())) {
                CatalogPlace place = CatalogCandidates.normalize(source);
                if (place == null || serverRulesBuilder.haversineKm(request.latitude(), request.longitude(),
                        place.latitude(), place.longitude()) > candidateRadiusKm) continue;
                candidates.putIfAbsent(place.externalId(), place);
                if (candidates.size() >= CatalogCandidates.MAX_CANDIDATES) break;
            }
            if (candidates.size() >= CatalogCandidates.MAX_CANDIDATES) break;
        }
        // Дополнительные запросы только по обязательным ID, которых нет в поиске.
        // Не превышаем фиксированный предел шести таких запросов на задачу.
        Map<String, CatalogPlace> prioritized = new LinkedHashMap<>();
        int lookups = 0;
        for (String id : request.constraints().requiredIds()) {
            CatalogPlace place = candidates.get(id);
            if (place == null) {
                if (++lookups > 6) throw new AiResponseException("REQUIRED_LOOKUP_LIMIT: не более шести уточнений обязательных мест");
                checkCurrent(jobId);
                switchService.requireEnabled(ServiceSwitch.Service.PLACES);
                place = CatalogCandidates.normalize(catalogClient.byId(id).orElse(null));
            }
            if (place == null || !id.equals(place.externalId()) ||
                    serverRulesBuilder.haversineKm(request.latitude(), request.longitude(),
                            place.latitude(), place.longitude()) > candidateRadiusKm)
                throw new AiResponseException("REQUIRED_PLACE_NOT_FOUND: обязательное место недоступно");
            prioritized.put(id, place);
        }
        if (!request.constraints().allowRevisit() && !candidates.isEmpty()) {
            var visited = jobService.visitedIds(ownerId, candidates.keySet());
            for (String id : visited) if (!prioritized.containsKey(id)) candidates.remove(id);
        }
        for (CatalogPlace p : candidates.values()) {
            if (prioritized.size() >= CatalogCandidates.MAX_CANDIDATES) break;
            prioritized.putIfAbsent(p.externalId(), p);
        }
        candidates = prioritized;
        if (request.partial() != null && !candidates.isEmpty()) {
            for (String id : jobService.existingCatalogIds(request.tripId(), candidates.keySet())) candidates.remove(id);
        }
        if (candidates.isEmpty()) throw new ExternalServiceException("NO_CANDIDATES: подходящие места 2ГИС не найдены");
        return List.copyOf(candidates.values());
    }

    private void checkCurrent(Long jobId) {
        switchService.requireEnabled(ServiceSwitch.Service.GENERATION);
        jobService.requireCurrent(jobId);
    }

    private WeatherForecast fetchWeather(RouteGenerationRequest request) {
        if (!switchService.isEnabled(ServiceSwitch.Service.WEATHER)) return null;
        try {
            return weatherClient.getForecast(request.latitude(), request.longitude(), request.startDate(), request.endDate());
        } catch (AccountAccessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Погода для поездки {} недоступна", request.tripId());
            return null;
        }
    }

    private static boolean wantsVenue(RouteGenerationRequest request) {
        return request.partial()==null && request.constraints().dailyPlanning()!=null
                && request.constraints().dailyPlanning().meals().stream().anyMatch(m->m.mode()==DailyPlanningSettings.MealMode.VENUE
                    && (m.preferences()==null || m.preferences().isBlank()));
    }

    /** Фразы поиска по интересам поездки: текущий предел шесть фраз на задачу. */
    private List<String> queryPhrases(RouteGenerationRequest request) {
        var base=request.groupInterests().queryPhrases(request.interests());
        if(!wantsVenue(request)) return base;
        var phrases=new java.util.LinkedHashSet<String>();
        if(!base.isEmpty()) phrases.add(base.getFirst());
        phrases.add("кафе");
        phrases.addAll(base);
        return phrases.stream().limit(6).toList();
    }
}
