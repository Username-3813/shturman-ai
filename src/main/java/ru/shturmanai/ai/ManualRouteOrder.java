package ru.shturmanai.ai;

import ru.shturmanai.entity.*;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import java.time.*;
import java.util.*;

/** Полный порядок затронутых дней. Планирование не меняет управляемые JPA-объекты. */
public final class ManualRouteOrder {
    private static final ServerRulesRouteBuilder PLANNER=new ServerRulesRouteBuilder();
    private ManualRouteOrder() {}

    public record DayState(Long dayId,LocalDate date,List<RoutePoint> points) {}
    public record Slot(Long pointId,LocalTime startTime,LocalTime endTime) {}
    public record DayOrder(Long dayId,List<Slot> points) {}
    public record Protection(Set<Long> visitExpenses,Set<Long> transportExpenses,boolean logisticsBooked) {}
    private record Original(DayState day,RoutePoint point,RoutePoint previous) {}
    private record Destination(DayState day,int index,Long previousId,LocalTime start,LocalTime end) {}

    /** Отложенная запись; существующие ID и все атрибуты посещения остаются на той же сущности. */
    public record Visit(RoutePoint original,RoutePoint planned,boolean changed,boolean timeOrDayChanged,
                        boolean clearOpeningWindows,boolean roadChanged) {
        public void apply() {
            if(!changed) return;
            original.setDayPlanId(planned.getDayPlanId());
            original.setOrderIndex(planned.getOrderIndex());
            if(timeOrDayChanged) {
                original.setStartTime(planned.getStartTime());
                original.setEndTime(planned.getEndTime());
                original.setDurationMinutes((int)Duration.between(planned.getStartTime(),planned.getEndTime()).toMinutes());
                original.setFixedTime(true);
                original.setOpeningHoursChecked(planned.isOpeningHoursChecked());
                if(clearOpeningWindows) original.setOpeningWindows(null);
            }
            if(roadChanged) {
                original.setTransportMode(planned.getTransportMode());
                original.setTransportMinutes(planned.getTransportMinutes());
                original.setTransportNote(planned.getTransportNote());
                original.setTransportCost(null); // неизвестная цена, никогда не 0
            }
        }
    }

    public record PlannedDay(DayState day,List<Visit> visits,boolean orderChanged,
                             boolean changed,DailyAgenda.Schedule agenda) {
        public List<RoutePoint> points() {return visits.stream().map(Visit::original).toList();}
    }
    public record Plan(List<PlannedDay> days,List<String> warnings) {
        public boolean changed() {return days.stream().anyMatch(PlannedDay::changed);}
    }

    public static Plan plan(RouteGenerationRequest request,List<DayState> current,List<DayOrder> desired,
                            Protection protection,List<DailyAgenda.Day> previousAgendas,
                            LocalDateTime now,boolean allowUnverifiedHours) {
        if(desired==null || desired.isEmpty() || desired.size()>14)
            throw new BadRequestException("Укажи от 1 до 14 затронутых дней");
        Map<Long,DayState> byDay=new LinkedHashMap<>();
        Map<Long,Original> originals=new HashMap<>();
        Set<LocalDate> dates=new HashSet<>();
        for(var day:current) {
            if(day==null || day.dayId()==null || day.date()==null || byDay.putIfAbsent(day.dayId(),day)!=null
                    || !dates.add(day.date())) throw new ConflictException("Дни маршрута некорректны");
            if(day.date().isBefore(request.startDate()) || day.date().isAfter(request.endDate())
                    || day.date().isBefore(now.toLocalDate()) || request.constraints().isRestDay(day.date()))
                throw new ConflictException("Нельзя менять прошедший день, день отдыха или день вне поездки");
            RoutePoint previous=null;
            for(var p:day.points()) {
                if(p.getId()==null || !Objects.equals(p.getDayPlanId(),day.dayId())
                        || originals.putIfAbsent(p.getId(),new Original(day,p,previous))!=null)
                    throw new ConflictException("Точки маршрута некорректны");
                previous=p;
            }
        }

        Map<Long,Destination> targets=new LinkedHashMap<>();
        Map<Long,List<Long>> order=new LinkedHashMap<>();
        for(var day:desired) {
            if(day==null || day.dayId()==null || day.points()==null || day.points().size()>14
                    || !byDay.containsKey(day.dayId()) || order.containsKey(day.dayId()))
                throw new BadRequestException("Укажи уникальные ID дней и не более 14 точек на день");
            var state=byDay.get(day.dayId());
            List<Long> ids=new ArrayList<>();
            for(var slot:day.points()) {
                if(slot==null || slot.pointId()==null || !originals.containsKey(slot.pointId())
                        || targets.containsKey(slot.pointId()) || (slot.startTime()==null)!=(slot.endTime()==null))
                    throw new BadRequestException("Укажи каждую существующую точку один раз и оба времени или ни одного");
                var original=originals.get(slot.pointId()).point();
                LocalTime start=slot.startTime()==null?original.getStartTime():slot.startTime();
                LocalTime end=slot.endTime()==null?original.getEndTime():slot.endTime();
                ManualSchedule.validateTimes(start,end);
                targets.put(slot.pointId(),new Destination(state,ids.size()+1,
                        ids.isEmpty()?null:ids.getLast(),start,end));
                ids.add(slot.pointId());
            }
            order.put(day.dayId(),List.copyOf(ids));
        }
        if(!order.keySet().equals(byDay.keySet()) || !targets.keySet().equals(originals.keySet()))
            throw new BadRequestException("Передай полный состав всех затронутых дней без добавления и удаления точек");

        Map<Long,Visit> visits=new HashMap<>();
        List<String> warnings=new ArrayList<>();
        for(var item:targets.entrySet()) {
            Long id=item.getKey();
            var old=originals.get(id);var next=item.getValue();var p=old.point();
            boolean dayChanged=!old.day().dayId().equals(next.day().dayId());
            boolean timeChanged=!Objects.equals(p.getStartTime(),next.start()) || !Objects.equals(p.getEndTime(),next.end());
            boolean moved=dayChanged || timeChanged;
            boolean orderChanged=p.getOrderIndex()!=next.index();
            var oldPrev=old.previous();
            Long oldPrevId=oldPrev==null?null:oldPrev.getId();
            boolean adjacencyChanged=dayChanged || !Objects.equals(oldPrevId,next.previousId());
            boolean roadChanged=adjacencyChanged || (next.previousId()!=null && p.getStartTime()==null && p.getEndTime()==null
                    && p.getTransportMode()==null && p.getTransportMinutes()==null);
            boolean changed=moved || orderChanged || roadChanged;

            if(changed && protection.logisticsBooked())
                throw new ConflictException("Сначала пересмотри бронирования логистики");
            if(changed && (p.isVisited() || ManualSchedule.isElapsed(p,old.day().date(),now)))
                throw new ConflictException("Нельзя менять посещённые или начавшиеся точки: "+id);
            if(moved && (p.isFixedTime() || p.hasBooking() || protection.visitExpenses().contains(id)
                    || protection.transportExpenses().contains(id)))
                throw new ConflictException("Время или дата посещения защищены: "+id);
            if(moved && next.day().date().equals(now.toLocalDate()) && !next.start().isAfter(now.toLocalTime()))
                throw new ConflictException("Новое время уже прошло: "+id);
            if(roadChanged && protectedRoad(p,protection))
                throw new ConflictException("Переезд защищён бронью, расходом, ценой или ручным вводом: "+id);
            if(roadChanged && (departed(oldPrev,old.day().date(),now)
                    || (next.previousId()!=null && departed(originals.get(next.previousId()).point(),
                            originals.get(next.previousId()).day().date(),now))))
                throw new ConflictException("Нельзя менять переезд после уже завершённого посещения: "+id);

            // Бронь и факт расхода защищают обе стороны старого входящего переезда и его окно.
            if(p.hasTransportBooking() || protection.transportExpenses().contains(id)) {
                if(oldPrev==null || next.previousId()==null || !oldPrevId.equals(next.previousId()))
                    throw new ConflictException("Защищённый переезд требует сохранения обеих точек");
                var newPrev=targets.get(oldPrevId);
                if(!old.day().dayId().equals(newPrev.day().dayId())
                        || !Objects.equals(oldPrev.getStartTime(),newPrev.start())
                        || !Objects.equals(oldPrev.getEndTime(),newPrev.end())
                        || !Objects.equals(p.getStartTime(),next.start()))
                    throw new ConflictException("Защищённый переезд требует сохранения времени обеих точек");
            }

            boolean checked=p.isOpeningHoursChecked();
            if(dayChanged) {
                // Снимок часов относится к старой дате. Не переносим подтверждение на другую дату.
                if(!allowUnverifiedHours)
                    throw new ConflictException("При переносе на другую дату проверь часы работы и укажи allowUnverifiedHours");
                checked=false;
            } else if(timeChanged) {
                checked=ManualSchedule.verifyHours(p,next.day().date(),next.start(),next.end(),allowUnverifiedHours);
            }
            if(moved && !checked) warnings.add("OPENING_HOURS_UNVERIFIED: "+id);

            var view=validationPoint(p,next,checked);
            if(roadChanged) {
                if(next.previousId()==null) {
                    view.setTransportMode(null);view.setTransportMinutes(null);view.setTransportNote(null);
                    if(oldPrev!=null || p.getTransportMode()!=null) warnings.add("TRANSPORT_REMOVED: "+id);
                } else {
                    var previous=originals.get(next.previousId()).point();
                    if(previous.getLatitude()==null || previous.getLongitude()==null || p.getLatitude()==null || p.getLongitude()==null)
                        throw new ConflictException("Нет координат для оценки переезда: "+id);
                    var estimate=PLANNER.preferredTransport(PLANNER.haversineKm(previous.getLatitude(),previous.getLongitude(),
                            p.getLatitude(),p.getLongitude()),request.preferences());
                    view.setTransportMode(TransportMode.valueOf(estimate.mode()));
                    view.setTransportMinutes(estimate.minutes());
                    view.setTransportNote("Оценка по расстоянию (ESTIMATE)");
                    warnings.add("TRANSPORT_ESTIMATED: "+id);
                }
            }
            visits.put(id,new Visit(p,view,changed,moved,dayChanged,roadChanged));
        }

        List<PlannedDay> result=new ArrayList<>();
        for(var entry:order.entrySet()) {
            var day=byDay.get(entry.getKey());
            var ordered=entry.getValue().stream().map(visits::get).toList();
            boolean orderChanged=!day.points().stream().map(RoutePoint::getId).toList().equals(entry.getValue());
            boolean changed=orderChanged || ordered.stream().anyMatch(Visit::changed);
            if(changed && protection.logisticsBooked()) throw new ConflictException("Сначала пересмотри бронирования логистики");
            var agenda=ManualSchedule.validate(request,day.date(),ordered.stream().map(Visit::planned).toList());
            if(changed && request.constraints().dailyPlanning()!=null) {
                var old=previousAgendas.stream().filter(d->Objects.equals(d.dayId(),day.dayId())).findFirst().orElse(null);
                var oldBlocks=old==null?List.<DailyAgenda.Block>of():old.schedule().blocks();
                var oldWarnings=old==null?List.<String>of():old.schedule().warnings();
                if(agenda.warnings().stream().anyMatch(w->w.startsWith("MEAL_NOT_PLANNED") && !oldWarnings.contains(w)))
                    throw new ConflictException("Изменение не оставляет времени для приёма пищи: "+day.date());
                if(day.points().stream().anyMatch(p->p.hasTransportBooking() || protection.transportExpenses().contains(p.getId()))
                        && !oldBlocks.equals(agenda.blocks()))
                    throw new ConflictException("Изменение перерывов затрагивает защищённый переезд");
                if(day.date().equals(now.toLocalDate())) {
                    var elapsed=oldBlocks.stream().filter(b->!b.start().isAfter(now.toLocalTime())).toList();
                    var actual=agenda.blocks().stream().filter(b->!b.start().isAfter(now.toLocalTime())).toList();
                    if(!elapsed.equals(actual)) throw new ConflictException("Нельзя перестраивать уже начавшиеся перерывы");
                }
            }
            if(changed) agenda.warnings().forEach(w->warnings.add(day.date()+": "+w));
            result.add(new PlannedDay(day,List.copyOf(ordered),orderChanged,changed,agenda));
        }
        return new Plan(List.copyOf(result),List.copyOf(warnings));
    }

    private static boolean protectedRoad(RoutePoint p,Protection protection) {
        return p.hasTransportBooking() || protection.transportExpenses().contains(p.getId()) || p.isManualTransport()
                || p.getTransportCost()!=null || (p.getTransportCostSource()!=null && p.getTransportCostSource()!=CostSource.ESTIMATE)
                || p.getLegPrice().getQuality()!=PriceTerms.Quality.UNKNOWN;
    }

    private static boolean departed(RoutePoint p,LocalDate date,LocalDateTime now) {
        return p!=null && date.equals(now.toLocalDate()) && (p.isVisited()
                || (p.getEndTime()!=null && !p.getEndTime().isAfter(now.toLocalTime())));
    }

    /** Только поля, необходимые общему валидатору времени, дороги и питания. */
    private static RoutePoint validationPoint(RoutePoint p,Destination target,boolean checked) {
        var copy=new RoutePoint();
        copy.setId(p.getId());copy.setDayPlanId(target.day().dayId());copy.setOrderIndex(target.index());
        copy.setName(p.getName());copy.setType(p.getType());
        copy.setLatitude(p.getLatitude());copy.setLongitude(p.getLongitude());
        copy.setDgisId(p.getDgisId());copy.setCatalogVerifiedAt(p.getCatalogVerifiedAt());
        copy.setStartTime(target.start());copy.setEndTime(target.end());copy.setOpeningHoursChecked(checked);
        copy.setTransportMode(p.getTransportMode());copy.setTransportMinutes(p.getTransportMinutes());
        copy.setTransportNote(p.getTransportNote());
        return copy;
    }
}
