package ru.shturmanai.ai;

import ru.shturmanai.entity.*;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.integration.catalog.CatalogPlace;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Частичное изменение существующих интервалов. Не сдвигает другие визиты и не удаляет точки. */
public final class PartialRoutePlanner {
    private final ServerRulesRouteBuilder planner = new ServerRulesRouteBuilder();

    public record Visit(RoutePoint original, CatalogPlace replacement, BigDecimal lat, BigDecimal lon,
                        LocalTime start, LocalTime end, String mode, Integer minutes, boolean transportChanged) {
        static Visit of(RoutePoint p) {
            return new Visit(p, null, p.getLatitude(), p.getLongitude(), p.getStartTime(), p.getEndTime(),
                    p.getTransportMode() == null ? null : p.getTransportMode().name(), p.getTransportMinutes(), false);
        }
        Visit withPlace(CatalogPlace p, LocalTime newEnd) {
            return new Visit(original, p, p.latitude(), p.longitude(), start, newEnd, mode, minutes, transportChanged);
        }
        Visit withTransport(ServerRulesRouteBuilder.TransportEstimate t) {
            return new Visit(original, replacement, lat, lon, start, end, t.mode(), t.minutes(), true);
        }
    }

    /** Ручные/подтверждённые места, времена и цены не изменяем автоматически. */
    public static boolean protectedVisit(RoutePoint p) {
        return p.isFixedTime() || p.hasBooking() || p.isRequiredPlace() || p.isVisited() || p.isPinned() || p.isManualTransport()
                || (p.getSource() != PointSource.AI && p.getSource() != PointSource.SERVER)
                || p.getCostEstimate() != null || p.getCostSource() == CostSource.MANUAL
                || p.getTransportCost() != null || p.getTransportCostSource() == CostSource.MANUAL
                || p.getDgisId() == null || p.getCatalogVerifiedAt() == null;
    }

    private static boolean protectedIncoming(RoutePoint p, LocalDate date, LocalDateTime now) {
        return p.hasTransportBooking() || p.isVisited() || p.isManualTransport() || p.getTransportCost() != null
                || p.getTransportCostSource() == CostSource.MANUAL || elapsed(p, date, now);
    }

    private static boolean elapsed(RoutePoint p, LocalDate date, LocalDateTime now) {
        return date.isBefore(now.toLocalDate()) || (date.equals(now.toLocalDate())
                && (p.getStartTime() == null || !p.getStartTime().isAfter(now.toLocalTime())));
    }

    /** Вызывается до приёма для исключения заведомо бесполезных платных задач. */
    public static boolean canAttempt(List<RoutePoint> ordered, LocalDate date, LocalDateTime now) {
        if (ordered.isEmpty() || ordered.size() > 14
                || ordered.stream().anyMatch(p -> p.getLatitude() == null || p.getLongitude() == null
                || p.getStartTime() == null || p.getEndTime() == null || !p.getEndTime().isAfter(p.getStartTime()))) return false;
        for (int i = 0; i < ordered.size(); i++) {
            if (replaceable(ordered, i, date, now)) return true;
        }
        return false;
    }

    public static boolean canAttemptPoint(List<RoutePoint> ordered, Long pointId, LocalDate date, LocalDateTime now) {
        if (!canAttempt(ordered,date,now)) return false;
        for (int i=0;i<ordered.size();i++)
            if (Objects.equals(pointId,ordered.get(i).getId())) return replaceable(ordered,i,date,now);
        return false;
    }

    private static boolean replaceable(List<RoutePoint> ordered, int i, LocalDate date, LocalDateTime now) {
        return !protectedVisit(ordered.get(i)) && !elapsed(ordered.get(i), date, now)
                && (i + 1 == ordered.size() || !protectedIncoming(ordered.get(i + 1), date, now));
    }

    /** Кандидаты уникальны в поездке. Новое место занимает прежний слот или более короткую его часть. */
    public List<Visit> planDay(RouteGenerationRequest request, LocalDate date, List<RoutePoint> ordered,
                               List<CatalogPlace> candidates, Set<String> used, LocalDateTime now) {
        return planDay(request, date, ordered, candidates, used, now, null, Map.of());
    }

    /** targets ограничивает затронутые точки; exact задаёт единственный одобренный ID для каждой. */
    public List<Visit> planDay(RouteGenerationRequest request, LocalDate date, List<RoutePoint> ordered,
                               List<CatalogPlace> candidates, Set<String> used, LocalDateTime now,
                               Set<Long> targets, Map<Long,String> exact) {
        List<Visit> visits = new ArrayList<>(ordered.stream().map(Visit::of).toList());
        if (request.constraints().isRestDay(date) || !canAttempt(ordered, date, now) || ordered.size() > ServerRulesRouteBuilder.policy(request).maxPointsPerDay())
            return visits;
        // Не трогаем некорректный день: он требует ручного исправления перед перестроением.
        if (!valid(request, date, visits) || (request.constraints().dailyPlanning()!=null && !agenda(request,date,visits).feasible())) return visits;
        var ranked = planner.rank(candidates, request,date);
        for (int i = 0; i < ordered.size(); i++) {
            if (!replaceable(ordered, i, date, now) || (targets != null && !targets.contains(ordered.get(i).getId()))) continue;
            Visit old = visits.get(i);
            if(request.constraints().dailyPlanning()!=null && agenda(request,date,visits).blocks().stream().anyMatch(b->
                    b.kind()==DailyAgenda.Kind.MEAL_VENUE && Objects.equals(b.pointOrder(),old.original().getOrderIndex()))) continue;
            for (var item : ranked) {
                CatalogPlace place = item.place();
                if (used.contains(place.externalId()) || (!exact.isEmpty()
                        && !Objects.equals(exact.get(old.original().getId()), place.externalId()))) continue;
                int duration = DailyAgenda.visitDuration(request,planner.typeOf(place),planner.durationOf(place));
                int start = old.start().toSecondOfDay() / 60;
                int end = start + duration;
                if (old.start().getSecond() != 0 || old.start().getNano() != 0
                        || end >= 24 * 60 || end * 60L > old.end().toSecondOfDay()
                        || CatalogOpeningHours.earliest(place.openingHours(), date, start, duration, end) != start) continue;

                List<Visit> trial = new ArrayList<>(visits);
                trial.set(i, old.withPlace(place, LocalTime.ofSecondOfDay(end * 60L)));
                updateIncoming(request, trial, i);
                if (i + 1 < trial.size()) updateIncoming(request, trial, i + 1);
                if (!valid(request, date, trial)) continue;
                if(request.constraints().dailyPlanning()!=null) {
                    var before=agenda(request,date,visits);
                    var after=agenda(request,date,trial);
                    if(!before.feasible() || !after.feasible() || !before.blocks().equals(after.blocks())
                            || ("FOOD".equals(planner.typeOf(place)) && after.blocks().stream().noneMatch(b->
                                b.kind()==DailyAgenda.Kind.MEAL_VENUE && Objects.equals(b.pointOrder(),old.original().getOrderIndex())))) continue;
                }
                if (date.equals(now.toLocalDate())) {
                    Visit next = trial.get(i);
                    int incoming = i == 0 ? BoundaryLegs.estimate(request.constraints().origin(date,request.startDate(),
                            request.latitude(),request.longitude()),next.lat(),next.lon(),request.preferences()).minutes() : next.minutes();
                    String inboundMode=i==0?BoundaryLegs.estimate(request.constraints().origin(date,request.startDate(),
                            request.latitude(),request.longitude()),next.lat(),next.lon(),request.preferences()).mode():next.mode();
                    if (Duration.between(now.toLocalTime(), next.start()).toMinutes()
                            < incoming+DailyAgenda.restAfterWalk(DailyAgenda.family(request),inboundMode)) continue;
                }
                visits = trial;
                used.add(place.externalId());
                break;
            }
        }
        return visits;
    }

    private void updateIncoming(RouteGenerationRequest request, List<Visit> visits, int i) {
        if (i == 0) return; // у первой точки путь не хранится
        Visit prev = visits.get(i - 1), cur = visits.get(i);
        var estimate = planner.preferredTransport(planner.haversineKm(prev.lat(), prev.lon(), cur.lat(), cur.lon()),
                request.preferences());
        visits.set(i, cur.withTransport(estimate));
    }

    private DailyAgenda.Schedule agenda(RouteGenerationRequest r,LocalDate date,List<Visit> visits) {
        var origin=r.constraints().origin(date,r.startDate(),r.latitude(),r.longitude());
        var destination=r.constraints().destination(date,r.endDate());
        List<DailyAgenda.Slot> slots=new ArrayList<>();
        for(int i=0;i<visits.size();i++) {
            var v=visits.get(i);
            var first=i==0?BoundaryLegs.estimate(origin,v.lat(),v.lon(),r.preferences()):null;
            String type=v.replacement()!=null?planner.typeOf(v.replacement()):v.original().getType()==null?"CUSTOM":v.original().getType().name();
            slots.add(new DailyAgenda.Slot(i+1,type,DailyAgenda.minute(v.start()),DailyAgenda.minute(v.end()),
                    i==0?first.mode():v.mode(),i==0?first.minutes():v.minutes(),v.replacement()!=null
                    ?CatalogOpeningHours.known(v.replacement().openingHours(),date)
                    :v.original().getDgisId()!=null && v.original().getCatalogVerifiedAt()!=null && v.original().isOpeningHoursChecked()));
        }
        var last=visits.isEmpty()?null:visits.getLast();
        var exit=last==null?new BoundaryLegs.Estimate(null,0,0):BoundaryLegs.estimate(destination,last.lat(),last.lon(),r.preferences());
        return DailyAgenda.evaluate(r.constraints().dailyPlanning(),DailyAgenda.family(r),r.constraints().start(date,r.startDate()),
                r.constraints().end(date,r.endDate()),slots,exit.mode(),exit.minutes());
    }

    private boolean valid(RouteGenerationRequest request, LocalDate date, List<Visit> visits) {
        var policy = ServerRulesRouteBuilder.policy(request);
        int start = request.constraints().start(date, request.startDate());
        int end = request.constraints().end(date, request.endDate());
        if (end <= start) return false;
        LocalTime previousEnd = LocalTime.ofSecondOfDay(start * 60L);
        var origin=request.constraints().origin(date,request.startDate(),request.latitude(),request.longitude());
        BigDecimal previousLat = origin==null?request.latitude():origin.latitude();
        BigDecimal previousLon = origin==null?request.longitude():origin.longitude();
        double walking = 0;
        for (int i = 0; i < visits.size(); i++) {
            Visit p = visits.get(i);
            if (p.lat() == null || p.lon() == null || p.start() == null || p.end() == null
                    || !p.end().isAfter(p.start()) || p.end().toSecondOfDay() > end * 60) return false;
            double km = planner.haversineKm(previousLat, previousLon, p.lat(), p.lon());
            var first = i == 0 ? BoundaryLegs.estimate(origin,p.lat(),p.lon(),request.preferences()) : null;
            Integer minutes = first != null ? Integer.valueOf(first.minutes()) : p.minutes();
            String mode = first != null ? first.mode() : p.mode();
            if (minutes == null || minutes < (i==0 && origin==null?0:1) || minutes > policy.maxTransferMinutes() || (mode == null && !(i==0 && origin==null))
                    || Duration.between(previousEnd, p.start()).toMinutes() < minutes + (i == 0 ? 0 : policy.bufferMinutes()))
                return false;
            if ("WALK".equals(mode)) walking += km * 1.3;
            previousLat = p.lat(); previousLon = p.lon(); previousEnd = p.end();
        }
        var exit=BoundaryLegs.estimate(request.constraints().destination(date,request.endDate()),
                previousLat,previousLon,request.preferences());
        return BoundaryLegs.fits(exit,end-previousEnd.toSecondOfDay()/60,policy,request.preferences(),walking);
    }
}
