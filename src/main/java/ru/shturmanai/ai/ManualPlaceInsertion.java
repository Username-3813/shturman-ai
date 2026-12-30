package ru.shturmanai.ai;

import ru.shturmanai.entity.*;
import ru.shturmanai.exception.ConflictException;
import java.time.*;
import java.util.*;

/** Вставка без перестановки и сдвига существующих посещений. До записи проверяет весь день. */
public final class ManualPlaceInsertion {
    private static final ServerRulesRouteBuilder PLANNER = new ServerRulesRouteBuilder();
    private ManualPlaceInsertion() {}

    public record Plan(int index, ServerRulesRouteBuilder.TransportEstimate incoming,
                       ServerRulesRouteBuilder.TransportEstimate outgoing, boolean openingHoursChecked,
                       DailyAgenda.Schedule agenda, List<String> warnings) {}

    /** Перед платным запросом проверяем основные ограничения, повторяем при записи. */
    public static void validateDate(RouteGenerationRequest request, LocalDate date, LocalTime start, LocalTime end,
                                    LocalDateTime now, boolean logisticsBooked) {
        ManualSchedule.validateTimes(start,end);
        if(date==null || date.isBefore(now.toLocalDate()) || date.isBefore(request.startDate())
                || date.isAfter(request.endDate()) || request.constraints().isRestDay(date))
            throw new ConflictException("Нельзя добавить посещение в прошедший день, день отдыха или день вне поездки");
        if(logisticsBooked) throw new ConflictException("Сначала пересмотри бронирования логистики");
        if(date.equals(now.toLocalDate()) && !start.isAfter(now.toLocalTime()))
            throw new ConflictException("Время нового посещения уже наступило");
        if(DailyAgenda.minute(start)<request.constraints().start(date,request.startDate())
                || DailyAgenda.minute(end)>request.constraints().end(date,request.endDate()))
            throw new ConflictException("Посещение за пределами дневного окна");
    }

    /** Непригодный интервал отклоняется ещё до запроса к каталогу. */
    public static int insertionIndex(RouteGenerationRequest request,List<RoutePoint> existing,LocalTime start,LocalTime end) {
        if(existing.size()>=ServerRulesRouteBuilder.policy(request).maxPointsPerDay())
            throw new ConflictException("Превышено число посещений по выбранному темпу");
        int index=0;
        LocalTime previousEnd=null;
        for(var p:existing) {
            if(p.getStartTime()==null || p.getEndTime()==null || p.getLatitude()==null || p.getLongitude()==null
                    || !p.getEndTime().isAfter(p.getStartTime()))
                throw new ConflictException("Сначала заполни время и координаты существующих посещений");
            if(previousEnd!=null && p.getStartTime().isBefore(previousEnd))
                throw new ConflictException("Сначала исправь пересечения существующего расписания");
            previousEnd=p.getEndTime();
            if(!p.getEndTime().isAfter(start)) index++;
            else if(p.getStartTime().isBefore(end))
                throw new ConflictException("Новое посещение пересекается с существующим");
        }
        return index;
    }

    public static void validateSuccessor(RoutePoint next,LocalDate date,LocalDateTime now,boolean linkedExpense) {
        if(next.isVisited() || ManualSchedule.isElapsed(next,date,now)
                || next.isManualTransport() || next.hasTransportBooking() || linkedExpense
                || next.getTransportCost()!=null
                || (next.getTransportCostSource()!=null && next.getTransportCostSource()!=CostSource.ESTIMATE)
                || next.getLegPrice().getQuality()!=PriceTerms.Quality.UNKNOWN)
            throw new ConflictException("Вставка изменит защищённый переезд к следующему посещению");
    }

    /** incoming/outgoing относятся только к новым связям; исходные сущности не меняются. */
    public static Plan plan(RouteGenerationRequest request, LocalDate date, List<RoutePoint> existing,
                            RoutePoint added, Set<Long> transportExpenses, boolean logisticsBooked,
                            DailyAgenda.Schedule previousAgenda, LocalDateTime now, boolean allowUnverifiedHours) {
        validateDate(request,date,added.getStartTime(),added.getEndTime(),now,logisticsBooked);
        int index=insertionIndex(request,existing,added.getStartTime(),added.getEndTime());
        var previous=index==0?null:existing.get(index-1);
        var next=index==existing.size()?null:existing.get(index);
        if(next!=null) validateSuccessor(next,date,now,transportExpenses.contains(next.getId()));
        var incoming=previous==null?null:estimate(request,previous,added);
        var outgoing=next==null?null:estimate(request,added,next);
        if(date.equals(now.toLocalDate())) {
            if(previous!=null && (previous.isVisited() || !previous.getEndTime().isAfter(now.toLocalTime())))
                throw new ConflictException("Нельзя менять дорогу после завершённого посещения");
            // Включая первый граничный переезд и семейный перерыв после ходьбы.
            requireFutureDeparture(request,date,added,incoming,now.toLocalTime());
            if(next!=null) {
                var oldRoad=previous==null?null:new ServerRulesRouteBuilder.TransportEstimate(
                        next.getTransportMode()==null?null:next.getTransportMode().name(),
                        next.getTransportMinutes()==null?0:next.getTransportMinutes(),true);
                if(previous!=null && (next.getTransportMode()==null || next.getTransportMinutes()==null))
                    throw new ConflictException("Сначала уточни существующий переезд");
                requireFutureDeparture(request,date,next,oldRoad,now.toLocalTime());
                requireFutureDeparture(request,date,next,outgoing,now.toLocalTime());
            }
        }
        boolean checked=ManualSchedule.verifyHours(added,date,added.getStartTime(),added.getEndTime(),allowUnverifiedHours);
        var candidate=view(added);
        candidate.setOpeningHoursChecked(checked);
        road(candidate,incoming);
        List<RoutePoint> planned=new ArrayList<>(existing);
        planned.add(index,candidate);
        if(next!=null) {
            var nextView=view(next);
            road(nextView,outgoing);
            planned.set(index+1,nextView);
        }
        var agenda=ManualSchedule.validate(request,date,planned);
        var oldBlocks=previousAgenda==null?List.<DailyAgenda.Block>of():previousAgenda.blocks();
        var oldWarnings=previousAgenda==null?List.<String>of():previousAgenda.warnings();
        if(agenda.warnings().stream().anyMatch(w->w.startsWith("MEAL_NOT_PLANNED") && !oldWarnings.contains(w)))
            throw new ConflictException("Вставка не оставляет времени для приёма пищи");
        if(existing.stream().anyMatch(p->p.hasTransportBooking() || transportExpenses.contains(p.getId()))
                && !oldBlocks.equals(agenda.blocks()))
            throw new ConflictException("Изменение перерывов затрагивает защищённый переезд");
        if(date.equals(now.toLocalDate()) && !oldBlocks.stream().filter(b->!b.start().isAfter(now.toLocalTime())).toList()
                .equals(agenda.blocks().stream().filter(b->!b.start().isAfter(now.toLocalTime())).toList()))
            throw new ConflictException("Нельзя менять уже начавшиеся перерывы");
        List<String> warnings=new ArrayList<>(agenda.warnings());
        if(!checked) warnings.add("OPENING_HOURS_UNVERIFIED");
        if(incoming!=null || outgoing!=null) {
            warnings.add("TRANSPORT_ESTIMATED");
            warnings.add("TRANSPORT_PRICE_UNKNOWN");
        }
        warnings.add("VISIT_PRICE_UNKNOWN");
        return new Plan(index,incoming,outgoing,checked,agenda,List.copyOf(warnings));
    }

    private static void requireFutureDeparture(RouteGenerationRequest r,LocalDate date,RoutePoint p,
            ServerRulesRouteBuilder.TransportEstimate road,LocalTime now) {
        var boundary=road==null?BoundaryLegs.estimate(r.constraints().origin(date,r.startDate(),r.latitude(),r.longitude()),
                p.getLatitude(),p.getLongitude(),r.preferences()):null;
        int minutes=road==null?boundary.minutes():road.minutes();
        String mode=road==null?boundary.mode():road.mode();
        int departure=DailyAgenda.minute(p.getStartTime())-minutes-DailyAgenda.restAfterWalk(DailyAgenda.family(r),mode);
        if(departure*60<=now.toSecondOfDay()) throw new ConflictException("Переезд уже мог начаться");
    }

    private static ServerRulesRouteBuilder.TransportEstimate estimate(RouteGenerationRequest r,RoutePoint a,RoutePoint b) {
        return PLANNER.preferredTransport(PLANNER.haversineKm(a.getLatitude(),a.getLongitude(),b.getLatitude(),b.getLongitude()),r.preferences());
    }

    public static void road(RoutePoint p,ServerRulesRouteBuilder.TransportEstimate estimate) {
        p.setTransportMode(estimate==null?null:TransportMode.valueOf(estimate.mode()));
        p.setTransportMinutes(estimate==null?null:estimate.minutes());
        p.setTransportNote(estimate==null?null:"Оценка по расстоянию (ESTIMATE)");
        p.setTransportCost(null);
        p.setTransportCostSource(null);
        p.setLegPrice(PriceTerms.unknown());
    }

    private static RoutePoint view(RoutePoint p) {
        var v=new RoutePoint();
        v.setName(p.getName()); v.setType(p.getType());
        v.setLatitude(p.getLatitude()); v.setLongitude(p.getLongitude());
        v.setDgisId(p.getDgisId()); v.setCatalogVerifiedAt(p.getCatalogVerifiedAt());
        v.setStartTime(p.getStartTime()); v.setEndTime(p.getEndTime());
        v.setOpeningHoursChecked(p.isOpeningHoursChecked());
        v.setTransportMode(p.getTransportMode()); v.setTransportMinutes(p.getTransportMinutes());
        return v;
    }
}
