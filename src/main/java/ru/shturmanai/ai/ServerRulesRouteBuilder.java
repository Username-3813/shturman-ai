package ru.shturmanai.ai;

import org.springframework.stereotype.Component;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.entity.SelectionMode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Детерминированное расписание для подтверждённых кандидатов в режимах AI и SERVER_RULES.
 *
 * Реализует правила:
 * <ul>
 *   <li>0.4 — взвешенная сумма нормированных признаков (начальные веса): интересы 30%, рейтинг 15%,
 *       отзывы 10%, близость 15%, бюджет 10%, группа 10%, разнообразие 5%, сезон 5%;
 *       сглаживание рейтинга (n×r + k×m)/(n + k), k задаётся профилем; объект без рейтинга
 *       остаётся кандидатом (V5-04);</li>
 *   <li>ГТ-048 — при равенстве: непокрытый интерес, рейтинг, ID по возрастанию;
 *       отсутствие рейтинга не исключает объект;</li>
 *   <li>ГТ-049 — длительности по рубрикам: музей 90, памятник 30, парк 60,
 *       кафе 60, зоопарк 120, прочее 45;</li>
 *   <li>ГТ-050 — темп: предел точек, буфер, предел переезда;</li>
 *   <li>ГТ-052 — резервное время переезда по гаверсинусу: walk 2 км → 39 минут
 *       (коэффициент 1,3, скорость 4 км/ч); оценка помечается ESTIMATE;</li>
 *   <li>ГТ-065 — цены без источника остаются неизвестными: стоимость не
 *       придумывается.</li>
 * </ul>
 * Результат формируется сервером и проходит строгую валидацию по снимку каталога.
 */
@Component
public class ServerRulesRouteBuilder {

    /** День окна планирования: 09:00…21:00 (ФТ-039, ГТ-050). */
    public static final LocalTime DAY_START = LocalTime.of(9, 0);
    public static final LocalTime DAY_END = LocalTime.of(21, 0);

    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final double WALK_SPEED_KMH = 4.0;
    private static final double CITY_SPEED_KMH = 20.0;
    private static final double DETOUR_COEFF = 1.3;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final TravelTimeResolver travelTimes;

    /** Live navigation remains disabled until provider licensing, tariff and contract gates are closed. */
    public ServerRulesRouteBuilder() {this(TravelTimeResolver.disabled());}
    public ServerRulesRouteBuilder(TravelTimeResolver travelTimes) {this.travelTimes=java.util.Objects.requireNonNull(travelTimes);}

    /** Внутренний кандидат с рассчитанным весом. */
    public record ScoredPlace(CatalogPlace place, double score, int interestMatches) {
    }

    public String build(RouteGenerationRequest request, List<CatalogPlace> candidates) {
        return build(request, candidates, SelectionMode.SERVER_RULES);
    }

    public String build(RouteGenerationRequest request, List<CatalogPlace> candidates, SelectionMode mode) {
        return buildInternal(request, candidates, mode, null, List.of(),java.util.Map.of());
    }

    /** The selected ID stays on its assigned date; no borrowing from another day. */
    public String buildByDay(RouteGenerationRequest request, java.util.Map<LocalDate,List<CatalogPlace>> selected,
                             SelectionMode mode, List<String> selectionWarnings) {
        return buildByDay(request,selected,mode,selectionWarnings,java.util.Map.of());
    }

    public String buildByDay(RouteGenerationRequest request, java.util.Map<LocalDate,List<CatalogPlace>> selected,
                             SelectionMode mode, List<String> selectionWarnings,java.util.Map<String,String> comments) {
        var all = selected.values().stream().flatMap(List::stream).toList();
        if (all.stream().map(CatalogPlace::externalId).distinct().count()!=all.size())
            throw new AiResponseException("DUPLICATE_DAILY_SELECTION");
        for (LocalDate date:selected.keySet())
            if (date.isBefore(request.startDate()) || date.isAfter(request.endDate()) ||
                    request.constraints().isRestDay(date) && !selected.get(date).isEmpty())
                throw new AiResponseException("INVALID_DAILY_SELECTION_DATE");
        return buildInternal(request, all, mode, selected, selectionWarnings,comments);
    }

    private String buildInternal(RouteGenerationRequest request, List<CatalogPlace> candidates, SelectionMode mode,
                                 java.util.Map<LocalDate,List<CatalogPlace>> selected, List<String> selectionWarnings,
                                 java.util.Map<String,String> comments) {
        long days = ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
        if (days < 1 || days > 14) throw new AiResponseException("INVALID_TRIP_DATES");
        RestDays.validate(request.constraints().restDays(),request.startDate(),request.endDate());
        if (request.constraints().activeDays(request.startDate(),request.endDate()) == 0) throw new AiResponseException("ALL_REST_DAYS");
        PacePolicy policy = policy(request);
        List<CatalogPlace> pool = new ArrayList<>(CatalogCandidates.index(candidates).values());

        var required = new java.util.HashSet<>(request.constraints().requiredIds());
        var available = pool.stream().map(CatalogPlace::externalId).collect(java.util.stream.Collectors.toSet());
        if (!available.containsAll(required)) throw new AiResponseException("REQUIRED_PLACE_NOT_FOUND: обязательное место недоступно");
        StringBuilder daysJson = new StringBuilder();
        List<String> warnings = new ArrayList<>(selectionWarnings);
        if (mode == SelectionMode.SERVER_RULES)
            warnings.add("AI_FALLBACK: маршрут построен серверным отбором без нейросети");
        warnings.add("COST_UNKNOWN: цены посещений и переездов не подтверждены");
        warnings.add("TIME_ESTIMATED: длительности посещений оценены; непроверенное время переезда помечено ESTIMATE, геометрия пути не подтверждена");

        if (request.constraints().dailyPlanning()!=null) request.constraints().dailyPlanning().validateChildren(request.childrenCount());
        if (request.constraints().logistics()!=null || request.constraints().dailyPlanning()!=null) {
            request.constraints().validateWindow(request.startDate(),request.endDate());
            if(request.constraints().logistics()!=null) warnings.add("BOUNDARY_COST_UNKNOWN: стоимость граничных переездов не рассчитана");
        }
        var matrix=travelTimes.session();
        for (int dayIndex = 0; dayIndex < days; dayIndex++) {
            LocalDate date = request.startDate().plusDays(dayIndex);
            if (request.constraints().isRestDay(date)) {
                if (dayIndex > 0) daysJson.append(',');
                appendDay(daysJson,date,List.of(),mode,request,comments);
                continue;
            }
            if (request.constraints().logistics()!=null) {
                if (request.constraints().origin(date,request.startDate(),request.latitude(),request.longitude())==null)
                    warnings.add("ORIGIN_NOT_SET: "+date+", дорога до первого посещения исключена");
                if (request.constraints().destination(date,request.endDate())==null)
                    warnings.add("DESTINATION_NOT_SET: "+date+", дорога после последнего посещения исключена");
            }
            var dayPool = selected==null ? pool : new ArrayList<>(CatalogCandidates.index(selected.getOrDefault(date,List.of())).values());
            int target = selected==null
                    ? Math.min(policy.maxPointsPerDay(), Math.max(required.size(),
                    (int) Math.ceil((double) pool.size() / request.constraints().activeDays(date,request.endDate()))))
                    : Math.min(policy.maxPointsPerDay(), dayPool.size());
            List<PlannedPoint> planned = planDay(dayPool, policy, request, target, date, required,matrix,warnings);
            if(request.constraints().dailyPlanning()!=null) {
                var schedule=agenda(request,date,planned);
                if(!schedule.feasible()) throw new AiResponseException("FAMILY_WINDOW_CONFLICT");
                schedule.warnings().forEach(w->warnings.add(date+": "+w));
            }
            for (PlannedPoint point : planned) {
                required.remove(point.place().externalId());
                if(point.transport().mode()!=null && point.transport().estimate() && !warnings.contains("NAVIGATION_ESTIMATE: время части переездов оценено"))
                    warnings.add("NAVIGATION_ESTIMATE: время части переездов оценено");
                if (!CatalogOpeningHours.known(point.place().openingHours(), date))
                    warnings.add("OPENING_HOURS_UNKNOWN: " + date + ", " + point.place().externalId());
            }
            if (planned.size() < minimumPoints(request)) {
                warnings.add("FEW_PLACES: в дне " + date + " меньше " + minimumPoints(request)
                        + " мест (" + planned.size() + ")");
            }
            if (planned.isEmpty()) warnings.add("DAY_NOT_BUILT: день " + date + " оставлен свободным"
                    + (request.constraints().logistics()!=null ? ", проверь временное окно и граничные переезды" : ""));
            if (dayIndex > 0) daysJson.append(',');
            appendDay(daysJson, date, planned, mode,request,comments);
        }

        if (!required.isEmpty()) throw new AiResponseException("REQUIRED_PLACE_NOT_SCHEDULED: обязательные места не помещаются в маршрут");
        return "{\"days\":[" + daysJson + "],\"warnings\":"
                + toJsonArray(warnings) + "}";
    }

    public static PacePolicy policy(RouteGenerationRequest request) {
        var base=request.preferences() != null && request.preferences().pacePolicy() != null
                ? request.preferences().pacePolicy()
                : PacePolicy.of(request.preferences() == null ? Pace.MODERATE : request.preferences().pace(),null,null);
        var family=DailyAgenda.family(request);
        return family==null?base:new PacePolicy(Math.min(base.maxPointsPerDay(),family.maxVisits()),base.bufferMinutes(),base.maxTransferMinutes());
    }

    public static int minimumPoints(RouteGenerationRequest request) {
        Pace pace = request.preferences() == null ? Pace.MODERATE : request.preferences().normalizedPace();
        int minimum = switch (pace) {
            case SLOW -> 3;
            case INTENSE -> 7;
            case INDIVIDUAL -> 1;
            default -> 5;
        };
        return Math.min(minimum, policy(request).maxPointsPerDay());
    }

    /** Public deterministic ranking; missing provider fields have neutral scores, not invented facts. */
    public List<ScoredPlace> rank(List<CatalogPlace> candidates, RouteGenerationRequest request) {
        return rank(candidates,request,request.startDate(),request.latitude(),request.longitude(),List.of());
    }

    public List<ScoredPlace> rank(List<CatalogPlace> candidates, RouteGenerationRequest request, LocalDate date) {
        return rank(candidates,request,date,request.latitude(),request.longitude(),List.of());
    }

    private List<ScoredPlace> rank(List<CatalogPlace> candidates,RouteGenerationRequest request,LocalDate date,
                                   BigDecimal anchorLat,BigDecimal anchorLon,List<CatalogPlace> chosen) {
        var parameters=request.plannerProfile().parameters();
        var w=parameters.weights();
        // Sort by stable ID before aggregates: the source order cannot change floating-point ties.
        var valid=CatalogCandidates.index(candidates).values().stream()
                .sorted(Comparator.comparing(CatalogPlace::externalId)).toList();
        List<String> interests=request.interests()==null?List.of():request.interests().stream()
                .filter(java.util.Objects::nonNull).map(this::normalize).filter(x->!x.isBlank()).distinct().toList();
        var uncovered=interests.stream().filter(i->chosen.stream().noneMatch(p->interestMatches(p,List.of(i))>0)).toList();
        int maxReviews=valid.stream().map(CatalogPlace::reviewsCount).filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue).max().orElse(0);
        double maxDistance=valid.stream().mapToDouble(p->haversineKm(anchorLat,anchorLon,p.latitude(),p.longitude())).max().orElse(0);
        double meanRating=valid.stream().filter(p->p.rating()!=null).mapToDouble(p->p.rating().doubleValue()).average().orElse(2.5);
        var categories=chosen.stream().map(this::categoryKey).filter(x->!x.isEmpty()).collect(java.util.stream.Collectors.toSet());
        List<ScoredPlace> scored=new ArrayList<>();
        for(CatalogPlace place:valid) {
            int matches=interestMatches(place,interests);
            double interestScore=interests.isEmpty()?0.5:Math.min(1.0,(double)matches/Math.max(1,Math.min(3,interests.size())));
            double ratingScore=smoothRating(place,meanRating,parameters.smoothingK());
            double reviewsScore=reviewScore(place.reviewsCount(),maxReviews,parameters.reviewNormalization());
            double distance=haversineKm(anchorLat,anchorLon,place.latitude(),place.longitude());
            double proximityScore=maxDistance==0?1.0:1.0-distance/maxDistance;
            // Catalogue contains neither confirmed admission prices nor a family-access guarantee.
            double budgetScore=0.5;
            double groupScore=request.groupInterests().score(place.name(),place.rubrics());
            String category=categoryKey(place);
            double diversityScore=category.isEmpty()?0.5:categories.contains(category)?0.0:1.0;
            double seasonScore=weatherScore(request,date,place);
            double total=(w.interests()*interestScore+w.rating()*ratingScore+w.reviews()*reviewsScore
                    +w.proximity()*proximityScore+w.budget()*budgetScore+w.group()*groupScore
                    +w.diversity()*diversityScore+w.season()*seasonScore)/100.0;
            scored.add(new ScoredPlace(place,total,matches));
        }
        scored.sort(Comparator.comparingDouble(ScoredPlace::score).reversed()
                .thenComparing((ScoredPlace x)->interestMatches(x.place(),uncovered),Comparator.reverseOrder())
                .thenComparing(ScoredPlace::interestMatches,Comparator.reverseOrder())
                .thenComparing(x->!CatalogOpeningHours.known(x.place().openingHours(),date))
                .thenComparingDouble(x->haversineKm(anchorLat,anchorLon,x.place().latitude(),x.place().longitude()))
                .thenComparing(x->x.place().rating(),Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(x->x.place().externalId()));
        return scored;
    }

    private double smoothRating(CatalogPlace place,double meanRating,int k) {
        if(place.rating()==null) return 0.5;
        double n=place.reviewsCount()==null?0:Math.max(0,place.reviewsCount());
        return (n*place.rating().doubleValue()+k*meanRating)/(n+k)/5.0;
    }

    private double reviewScore(Integer count,int maximum,PlannerProfile.ReviewNormalization normalization) {
        if(count==null) return 0.5;
        if(maximum<=0) return 0;
        return normalization==PlannerProfile.ReviewNormalization.LOG_MAX
                ?Math.log1p(count)/Math.log1p(maximum):(double)count/maximum;
    }

    private String categoryKey(CatalogPlace place) {
        return place.rubrics().stream().map(this::normalize).sorted().findFirst().orElse("");
    }

    /** Soft preference only, never infer closure, safety or confirmed price from forecast. */
    private double weatherScore(RouteGenerationRequest request,LocalDate date,CatalogPlace place) {
        if(request.weather()==null || date==null) return 0.5;
        var day=request.weather().days().stream().filter(d->date.equals(d.date())).findFirst().orElse(null);
        if(day==null || day.precipitationProb()==null || day.precipitationProb()<70) return 0.5;
        return switch(PlaceExposureClassifier.classify(place)) {
            case INDOOR -> 0.8;
            case OUTDOOR -> 0.2;
            default -> 0.5;
        };
    }

    /** A concise explanation uses only matching interests and verified catalogue fields. */
    public String explanation(RouteGenerationRequest request,CatalogPlace place,SelectionMode mode) {
        var parts=new ArrayList<String>();
        parts.add(mode==SelectionMode.AI?"Выбрано ИИ из каталога 2ГИС, расписание составлено сервером":"Выбрано сервером из каталога 2ГИС");
        if(request.constraints().requiredIds().contains(place.externalId())) parts.add("обязательное место");
        if(request.interests()!=null && interestMatches(place,request.interests())>0) parts.add("соответствует интересам поездки");
        if(place.rating()!=null) parts.add("рейтинг 2ГИС: "+place.rating().stripTrailingZeros().toPlainString());
        if(place.reviewsCount()!=null) parts.add("отзывов: "+place.reviewsCount());
        return String.join(". ",parts);
    }

    private int interestMatches(CatalogPlace place, List<String> interests) {
        if (interests.isEmpty()) return 0;
        String haystack = normalize(place.name() + " " + String.join(" ", place.rubrics()));
        int matches = 0;
        for (String interest : interests) {
            String key = normalize(interest);
            if (key.isEmpty()) continue;
            // частичное совпадение: «история» соответствует «исторический»
            String stem = key.length() > 5 ? key.substring(0, key.length() - 2) : key;
            if (haystack.contains(key) || (stem.length() >= 4 && haystack.contains(stem))) {
                matches++;
            }
        }
        return matches;
    }

    /** Время считаем в минутах от полуночи: переход через полночь невозможен. */
    private List<PlannedPoint> planDay(List<CatalogPlace> pool, PacePolicy policy,
                                       RouteGenerationRequest request, int target, LocalDate date, java.util.Set<String> required,
                                       TravelTimeResolver.Session matrix,List<String> warnings) {
        List<PlannedPoint> result = new ArrayList<>();
        int cursor = request.constraints().start(date, request.startDate());
        int dayEnd = request.constraints().end(date, request.endDate());
        var origin = request.constraints().origin(date,request.startDate(),request.latitude(),request.longitude());
        var destination = request.constraints().destination(date,request.endDate());
        BigDecimal prevLat = origin==null?request.latitude():origin.latitude();
        BigDecimal prevLon = origin==null?request.longitude():origin.longitude();
        double walkingKm = 0;
        RoutePreferences prefs = request.preferences();
        var family=DailyAgenda.family(request);

        while (result.size() < target && !pool.isEmpty()) {
            var prior=request.constraints().dailyPlanning()==null?null:agenda(request,date,result);
            int priorMeals=prior==null?0:prior.mealCount();
            ScoredPlace chosen = null;
            TransportEstimate chosenTransport = null;
            int chosenStart = 0;
            int chosenEnd = 0;
            double chosenWalkKm = 0;
            // Приоритет обязательным местам; обычные кандидаты не занимают их слоты.
            var ordered = rank(pool,request,date,prevLat,prevLon,result.stream().map(PlannedPoint::place).toList());
            int currentCursor=cursor;
            boolean upcomingMeal=request.constraints().dailyPlanning()!=null && request.constraints().dailyPlanning().meals().stream()
                    .anyMatch(m->m.mode()==DailyPlanningSettings.MealMode.VENUE && (m.preferences()==null || m.preferences().isBlank())
                        && DailyAgenda.minute(m.windowStart())<=currentCursor+60 && DailyAgenda.minute(m.windowEnd())>currentCursor
                        && prior.blocks().stream().noneMatch(b->b.kind()==DailyAgenda.Kind.MEAL_VENUE && b.meal()==m.kind()));
            ordered.sort(Comparator.<ScoredPlace,Boolean>comparing(p -> !required.contains(p.place().externalId()))
                    .thenComparing(p->!upcomingMeal || !"FOOD".equals(typeOf(p.place()))));
            for (ScoredPlace candidate : ordered) {
                double distance = haversineKm(prevLat, prevLon, candidate.place().latitude(), candidate.place().longitude());
                TransportEstimate transport;
                if(result.isEmpty() && origin==null) transport=new TransportEstimate(null,0,true);
                else {
                    var estimate=preferredTransport(distance,prefs);
                    // Explicit no-route is not converted into a fictitious straight-line route.
                    var pair=new TravelTimeResolver.Pair(prevLat,prevLon,candidate.place().latitude(),candidate.place().longitude(),estimate.mode());
                    var state=matrix.lookup(pair).state();
                    transport=matrix.resolve(pair,estimate);
                    if(transport==null){
                        String warning=state==TravelTimeResolver.State.NO_ROUTE
                                ?"NAVIGATION_NO_ROUTE: "+date+", "+candidate.place().externalId()
                                :"NAVIGATION_LIMIT: "+date;
                        if(!warnings.contains(warning)) warnings.add(warning);
                        continue;
                    }
                }
                if (transport.minutes() > policy.maxTransferMinutes()
                        || (family!=null && "WALK".equals(transport.mode()) && transport.minutes()>family.maxContinuousWalkMinutes())) continue;
                double walkKm = "WALK".equals(transport.mode()) ? distance * DETOUR_COEFF : 0;
                if (prefs != null && prefs.maxDailyWalkingKm() > 0
                        && walkingKm + walkKm > prefs.maxDailyWalkingKm()) continue;
                String type=typeOf(candidate.place());
                int start = cursor + transport.minutes() + DailyAgenda.restAfterWalk(family,transport.mode())
                        + (result.isEmpty() ? 0 : policy.bufferMinutes());
                int duration = DailyAgenda.visitDuration(request,type,durationOf(candidate.place()));
                var exit = BoundaryLegs.estimate(destination,candidate.place().latitude(),candidate.place().longitude(),prefs);
                boolean mandatory=required.contains(candidate.place().externalId());
                int visitLimit=dayEnd;
                if(!mandatory && "FOOD".equals(type) && request.constraints().dailyPlanning()!=null) {
                    if(!CatalogOpeningHours.known(candidate.place().openingHours(),date)) continue;
                    int earliest=start;
                    var meal=request.constraints().dailyPlanning().meals().stream()
                            .filter(m->m.mode()==DailyPlanningSettings.MealMode.VENUE && (m.preferences()==null || m.preferences().isBlank())
                                && Math.max(earliest,DailyAgenda.minute(m.windowStart()))+m.durationMinutes()<=Math.min(dayEnd,DailyAgenda.minute(m.windowEnd()))
                                && prior.blocks().stream().noneMatch(b->b.kind()==DailyAgenda.Kind.MEAL_VENUE && b.meal()==m.kind()))
                            .min(Comparator.comparing(DailyPlanningSettings.Meal::windowStart)).orElse(null);
                    if(meal==null) continue;
                    start=Math.max(start,DailyAgenda.minute(meal.windowStart()));
                    duration=meal.durationMinutes();
                    visitLimit=Math.min(dayEnd,DailyAgenda.minute(meal.windowEnd()));
                }
                // Search later slots when a meal would be displaced; bounded by the local day.
                for (int attempt=start; attempt+duration<=visitLimit; attempt++) {
                    start=CatalogOpeningHours.earliest(candidate.place().openingHours(),date,attempt,duration,visitLimit);
                    if(start<0) break;
                    int end=start+duration;
                    if(!BoundaryLegs.fits(exit,dayEnd-end,policy,prefs,walkingKm+walkKm)) break;
                    if(request.constraints().dailyPlanning()!=null) {
                        var trial=new ArrayList<>(result);
                        trial.add(new PlannedPoint(candidate.place(),LocalTime.ofSecondOfDay(start*60L),
                                LocalTime.ofSecondOfDay(end*60L),duration,transport));
                        var schedule=agenda(request,date,trial);
                        boolean foodAssigned=schedule.blocks().stream().anyMatch(b->b.kind()==DailyAgenda.Kind.MEAL_VENUE
                                && java.util.Objects.equals(b.pointOrder(),trial.size()));
                        if(!schedule.feasible()) break;
                        if(!mandatory && (schedule.mealCount()<priorMeals
                                || ("FOOD".equals(type) && !foodAssigned))) {
                            attempt=start; continue;
                        }
                    }
                    chosen=candidate;chosenTransport=transport;chosenStart=start;chosenEnd=end;chosenWalkKm=walkKm;
                    break;
                }
                if(chosen!=null) break;
            }
            if (chosen == null) break;
            result.add(new PlannedPoint(chosen.place(), LocalTime.ofSecondOfDay(chosenStart * 60L),
                    LocalTime.ofSecondOfDay(chosenEnd * 60L), chosenEnd - chosenStart, chosenTransport));
            cursor = chosenEnd+DailyAgenda.restAfterWalk(family,typeOf(chosen.place()));
            walkingKm += chosenWalkKm;
            prevLat = chosen.place().latitude();
            prevLon = chosen.place().longitude();
            String selectedId=chosen.place().externalId();
            pool.removeIf(p->p.externalId().equals(selectedId));
        }
        return result;
    }

    private DailyAgenda.Schedule agenda(RouteGenerationRequest request,LocalDate date,List<PlannedPoint> points) {
        List<DailyAgenda.Slot> slots=new ArrayList<>();
        for(int i=0;i<points.size();i++) {
            var p=points.get(i);
            slots.add(new DailyAgenda.Slot(i+1,typeOf(p.place()),DailyAgenda.minute(p.start()),DailyAgenda.minute(p.end()),
                    p.transport().mode(),p.transport().minutes(),CatalogOpeningHours.known(p.place().openingHours(),date)));
        }
        var last=points.isEmpty()?null:points.getLast().place();
        var exit=last==null?new BoundaryLegs.Estimate(null,0,0):BoundaryLegs.estimate(
                request.constraints().destination(date,request.endDate()),last.latitude(),last.longitude(),request.preferences());
        return DailyAgenda.evaluate(request.constraints().dailyPlanning(),DailyAgenda.family(request),
                request.constraints().start(date,request.startDate()),request.constraints().end(date,request.endDate()),
                slots,exit.mode(),exit.minutes());
    }

    public TransportEstimate preferredTransport(double km, RoutePreferences prefs) {
        int walk = Math.max(1, (int) Math.ceil(60 * km * DETOUR_COEFF / WALK_SPEED_KMH));
        int city = Math.max(1, (int) Math.ceil(60 * km * DETOUR_COEFF / CITY_SPEED_KMH));
        String preference = prefs == null || prefs.transportPreference() == null ? "COMBINED" : prefs.transportPreference();
        return switch (preference) {
            case "WALK" -> new TransportEstimate("WALK", walk, true);
            case "PUBLIC_TRANSPORT" -> new TransportEstimate("OTHER", city, true);
            case "TAXI" -> new TransportEstimate("TAXI", city, true);
            case "CARSHARING" -> new TransportEstimate("CAR", city, true);
            default -> km <= 1.2 && walk <= 30
                    ? new TransportEstimate("WALK", walk, true)
                    : new TransportEstimate("OTHER", city, true);
        };
    }

    /** Длительность посещения по рубрикам (ГТ-049): первая подходящая запись справочника. */
    public int durationOf(CatalogPlace place) {
        String haystack = normalize(String.join(" ", place.rubrics()) + " " + normalize(place.name()));
        if (haystack.contains("музей") || haystack.contains("выставк")) return 90;
        if (haystack.contains("памятник") || haystack.contains("смотров")) return 30;
        // «Зоопарк» проверяется раньше «парка»: слово «Зоопарки» содержит «парк»
        if (haystack.contains("зоопарк") || haystack.contains("парк развлеч")
                || haystack.contains("аттракцион") || haystack.contains("аквапарк")) return 120;
        if (haystack.contains("парк") || haystack.contains("набережн") || haystack.contains("сквер")) return 60;
        if (haystack.contains("кафе") || haystack.contains("ресторан") || haystack.contains("кофе")) return 60;
        return 45; // прочее или нет рубрики
    }

    /** Тип точки по рубрикам (контракт ИИ: ATTRACTION, EVENT, FOOD, WALK, SHOPPING, CUSTOM). */
    public String typeOf(CatalogPlace place) {
        String haystack = normalize(String.join(" ", place.rubrics()) + " " + normalize(place.name()));
        if (haystack.contains("кафе") || haystack.contains("ресторан") || haystack.contains("кофе")) return "FOOD";
        if (haystack.contains("парк") || haystack.contains("набережн") || haystack.contains("сквер")) return "WALK";
        if (haystack.contains("магазин") || haystack.contains("рынок") || haystack.contains("торговый")) return "SHOPPING";
        if (haystack.contains("театр") || haystack.contains("концерт") || haystack.contains("кино")) return "EVENT";
        return "ATTRACTION";
    }

    /**
     * Резервная оценка времени переезда по гаверсинусу (ГТ-052).
     * Тест ходьбы: 2 км, коэффициент 1,3, скорость 4 км/ч → 39 минут.
     */
    public TransportEstimate estimateTransport(BigDecimal fromLat, BigDecimal fromLon,
                                               BigDecimal toLat, BigDecimal toLon) {
        return preferredTransport(haversineKm(fromLat, fromLon, toLat, toLon), null);
    }

    public record TransportEstimate(String mode, int minutes, boolean estimate) {
    }

    /** Расстояние по прямой: гаверсинус, радиус Земли 6371 км (ГТ-052). */
    public double haversineKm(BigDecimal lat1, BigDecimal lon1, BigDecimal lat2, BigDecimal lon2) {
        if (lat1 == null || lon1 == null || lat2 == null || lon2 == null) return 0.0;
        double dLat = Math.toRadians(lat2.doubleValue() - lat1.doubleValue());
        double dLon = Math.toRadians(lon2.doubleValue() - lon1.doubleValue());
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1.doubleValue()))
                * Math.cos(Math.toRadians(lat2.doubleValue()))
                * Math.pow(Math.sin(dLon / 2), 2);
        return EARTH_RADIUS_KM * 2 * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    // ------------------------------------------------------------------
    // Формирование JSON серверного плана
    // ------------------------------------------------------------------

    private void appendDay(StringBuilder sb, LocalDate date, List<PlannedPoint> planned,
                           SelectionMode mode, RouteGenerationRequest request,java.util.Map<String,String> comments) {
        sb.append("{\"date\":\"").append(date).append("\",");
        sb.append("\"title\":").append(quote(request.constraints().isRestDay(date) ? "День отдыха" : "День " + date)).append(',');
        String summary=request.constraints().isRestDay(date) ? "День отдыха без запланированных посещений" : planned.isEmpty()
                ? "Свободное время: нет подходящих подтверждённых мест" : "Расписание составлено сервером по каталогу 2ГИС";
        var reasons=planned.stream().map(p->comments.get(p.place().externalId())).filter(c->c!=null && !c.isBlank()).toList();
        if(!reasons.isEmpty()) {
            summary+=". Комментарии выбора ИИ (не подтверждённые сведения): "+String.join("; ",reasons);
            if(summary.codePointCount(0,summary.length())>2000) summary=summary.substring(0,summary.offsetByCodePoints(0,2000));
        }
        sb.append("\"summary\":").append(quote(summary)).append(',');
        sb.append("\"points\":[");
        for (int i = 0; i < planned.size(); i++) {
            if (i > 0) sb.append(',');
            PlannedPoint point = planned.get(i);
            sb.append("{\"dgisId\":").append(quote(point.place().externalId()));
            sb.append(",\"name\":").append(quote(point.place().name()));
            sb.append(",\"type\":\"").append(typeOf(point.place())).append('"');
            if (point.place().address() != null) {
                sb.append(",\"address\":").append(quote(point.place().address()));
            }
            sb.append(",\"latitude\":").append(point.place().latitude());
            sb.append(",\"longitude\":").append(point.place().longitude());
            sb.append(",\"startTime\":\"").append(point.start()).append('"');
            sb.append(",\"endTime\":\"").append(point.end()).append('"');
            sb.append(",\"durationMinutes\":").append(point.duration());
            // ГТ-065: цены без источника остаются неизвестными — стоимость не указываем
            sb.append(",\"description\":").append(quote(explanation(request,point.place(),mode)));
            if (i > 0) {
                TransportEstimate t = point.transport();
                sb.append(",\"transportFromPrevious\":{\"mode\":\"").append(t.mode())
                        .append("\",\"minutes\":").append(t.minutes())
                        .append(",\"cost\":null,\"note\":").append(quote(t.estimate()
                                ?"оценка по расстоянию (ESTIMATE)":"время подтверждено матрицей (MATRIX)")).append('}');
            }
            sb.append('}'); // закрываем объект точки
        }
        sb.append("]}");
    }

    private String toJsonArray(List<String> values) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(quote(values.get(i)));
        }
        return sb.append(']').toString();
    }

    private String quote(String value) {
        return JSON.writeValueAsString(value);
    }

    private String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private record PlannedPoint(CatalogPlace place, LocalTime start, LocalTime end,
                                int duration, TransportEstimate transport) {
    }
}
