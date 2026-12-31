package ru.shturmanai.ai;

import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.integration.catalog.CatalogPlace;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Date-scoped catalogue contract. Model output never supplies catalogue facts. */
public final class DailyCatalogSelection {
    public static final int CANDIDATES_DEFAULT = 12;
    public static final int POINTS_DEFAULT = 10;
    public static final int DAYS_PER_CALL = 7;
    public static final int MAX_COMMENT = 240;
    private DailyCatalogSelection() {}

    public record Day(LocalDate date, List<CatalogPlace> candidates, int maxPoints) {
        public Day {
            candidates = List.copyOf(candidates);
            if (date == null || candidates.size() > CANDIDATES_DEFAULT || maxPoints < 1 || maxPoints > POINTS_DEFAULT)
                throw invalid();
        }
    }

    /** Assign each ID to one eligible date, before any provider call. Required IDs get first priority. */
    public static List<Day> allocate(RouteGenerationRequest request, List<CatalogPlace> candidates,
                                     ServerRulesRouteBuilder rules, int maxCandidates, int maxPoints) {
        if (maxCandidates < 1 || maxCandidates > CANDIDATES_DEFAULT || maxPoints < 1 || maxPoints > POINTS_DEFAULT)
            throw new AiResponseException("INVALID_DAILY_SELECTION_LIMIT");
        long count = ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
        if (count < 1 || count > 14) throw new AiResponseException("INVALID_TRIP_DATES");
        int dailyMax = Math.min(maxPoints, ServerRulesRouteBuilder.policy(request).maxPointsPerDay());
        Map<LocalDate,List<CatalogPlace>> buckets = new LinkedHashMap<>();
        for (LocalDate d = request.startDate(); !d.isAfter(request.endDate()); d = d.plusDays(1))
            if (!request.constraints().isRestDay(d)) buckets.put(d, new ArrayList<>());
        if (buckets.isEmpty()) throw new AiResponseException("ALL_REST_DAYS");
        Map<String,CatalogPlace> index = CatalogCandidates.index(candidates);
        Set<String> required = new HashSet<>(request.constraints().requiredIds());
        if (!index.keySet().containsAll(required)) throw new AiResponseException("REQUIRED_PLACE_NOT_FOUND");
        var eligibility = new HashMap<String,List<LocalDate>>();
        var scores = new HashMap<LocalDate,Map<String,Double>>();
        for (LocalDate d: buckets.keySet()) {
            var dayScores = new HashMap<String,Double>();
            for (var entry:rules.rank(List.copyOf(index.values()),request,d))
                dayScores.put(entry.place().externalId(),entry.score());
            scores.put(d,dayScores);
        }
        for (CatalogPlace p:index.values()) {
            int duration = DailyAgenda.visitDuration(request,rules.typeOf(p),rules.durationOf(p));
            var dates = buckets.keySet().stream().filter(d ->
                CatalogOpeningHours.earliest(p.openingHours(),d,request.constraints().start(d,request.startDate()),
                    duration,request.constraints().end(d,request.endDate())) >= 0).toList();
            eligibility.put(p.externalId(),dates);
        }
        List<CatalogPlace> places = new ArrayList<>(index.values());
        places.sort(Comparator.comparing((CatalogPlace p)->!required.contains(p.externalId()))
                .thenComparingInt(p->eligibility.get(p.externalId()).size())
                .thenComparing((CatalogPlace p)->scores.values().stream().mapToDouble(m->m.getOrDefault(p.externalId(),0.0)).max().orElse(0),
                        Comparator.reverseOrder())
                .thenComparing(CatalogPlace::externalId));
        for (CatalogPlace p:places) {
            boolean mandatory=required.contains(p.externalId());
            var chosen=eligibility.get(p.externalId()).stream()
                .filter(d->buckets.get(d).size()<maxCandidates)
                .filter(d->!mandatory || buckets.get(d).stream().filter(x->required.contains(x.externalId())).count()<dailyMax)
                .min(Comparator.<LocalDate>comparingInt(d->buckets.get(d).size())
                        .thenComparingDouble(d->distance(rules,buckets.get(d),p))
                        .thenComparing(d->scores.get(d).get(p.externalId()),Comparator.reverseOrder())
                        .thenComparing(Comparator.naturalOrder())).orElse(null);
            if(chosen==null) {
                if(mandatory) throw new AiResponseException("REQUIRED_PLACE_NOT_SCHEDULED: нет допустимого дня");
            } else buckets.get(chosen).add(p);
        }
        return buckets.entrySet().stream().map(e->new Day(e.getKey(),
                rules.rank(e.getValue(),request,e.getKey()).stream().map(ServerRulesRouteBuilder.ScoredPlace::place).toList(),
                dailyMax)).toList();
    }

    private static double distance(ServerRulesRouteBuilder rules,List<CatalogPlace> bucket,CatalogPlace p) {
        return bucket.stream().mapToDouble(x->rules.haversineKm(x.latitude(),x.longitude(),p.latitude(),p.longitude())).min().orElse(0);
    }

    /** At most two calls per full generation; days without candidates and rest days are not sent. */
    public static List<List<Day>> groups(List<Day> days) {
        var active=days.stream().filter(d->!d.candidates().isEmpty()).toList();
        if(active.size()>14) throw invalid();
        List<List<Day>> result=new ArrayList<>();
        for(int start=0;start<active.size();start+=DAYS_PER_CALL)
            result.add(List.copyOf(active.subList(start,Math.min(active.size(),start+DAYS_PER_CALL))));
        return List.copyOf(result);
    }

    public record Parsed(Map<LocalDate,List<CatalogPlace>> places, Map<String,String> comments) {}

    public static Map<LocalDate,List<CatalogPlace>> parse(String raw,List<Day> sent,JsonMapper mapper) {
        return parseDetailed(raw,sent,mapper).places();
    }

    /** Validate strict shape first and then membership/date/duplicates. One bad field rejects the whole group. */
    public static Parsed parseDetailed(String raw,List<Day> sent,JsonMapper mapper) {
        if(raw==null || raw.length()>65536 || sent.isEmpty() || sent.size()>DAYS_PER_CALL) throw invalid();
        try {
            JsonNode root=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(raw);
            exact(root,"days");
            var list=root.get("days");
            if(!list.isArray() || list.size()!=sent.size()) throw invalid();
            for(var day:list) {
                exact(day,"date","points");
                if(!day.get("date").isString() || !day.get("date").asString().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                        || !day.get("points").isArray() || day.get("points").size()>POINTS_DEFAULT) throw invalid();
                for(var point:day.get("points")) {
                    exact(point,"dgis_id","comment");
                    if(!point.get("dgis_id").isString() || !point.get("comment").isString()) throw invalid();
                    String id=point.get("dgis_id").asString(), comment=point.get("comment").asString();
                    if(id.isBlank() || id.length()>128 || comment.codePointCount(0,comment.length())>MAX_COMMENT
                            || comment.chars().anyMatch(Character::isISOControl)) throw invalid();
                }
            }
            Map<LocalDate,Day> lookup=new HashMap<>();
            for(Day d:sent) if(lookup.putIfAbsent(d.date(),d)!=null) throw invalid();
            Map<LocalDate,List<CatalogPlace>> selected=new LinkedHashMap<>();
            Set<String> used=new HashSet<>();
            Map<String,String> comments=new LinkedHashMap<>();
            for(var day:list) {
                LocalDate date=LocalDate.parse(day.get("date").asString());
                Day allowed=lookup.get(date);
                if(allowed==null || selected.containsKey(date) || day.get("points").size()>allowed.maxPoints()) throw invalid();
                var allowedIds=CatalogCandidates.index(allowed.candidates());
                List<CatalogPlace> places=new ArrayList<>();
                for(var point:day.get("points")) {
                    String id=point.get("dgis_id").asString();
                    if(!used.add(id) || !allowedIds.containsKey(id)) throw invalid();
                    places.add(allowedIds.get(id));
                    comments.put(id,point.get("comment").asString());
                }
                selected.put(date,List.copyOf(places));
            }
            return new Parsed(Collections.unmodifiableMap(selected),Collections.unmodifiableMap(comments));
        } catch(RuntimeException e) {throw invalid();}
    }

    private static void exact(JsonNode n,String... fields) {
        if(n==null || !n.isObject() || n.size()!=fields.length || Arrays.stream(fields).anyMatch(f->!n.has(f))) throw invalid();
    }

    private static AiResponseException invalid() {
        return new AiResponseException("INVALID_DAILY_CATALOG_SELECTION: некорректный ответ отбора по дням");
    }
}
