package ru.shturmanai.ai;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import ru.shturmanai.entity.RoutePoint;
import tools.jackson.databind.json.JsonMapper;

/** Серверные интервалы; занятые минуты не пересекаются с визитами, дорогой и отдыхом. */
public final class DailyAgenda {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private DailyAgenda() {}
    public enum Kind { MEAL_BREAK,MEAL_VENUE,REST }
    public record Block(Kind kind,DailyPlanningSettings.MealKind meal,LocalTime start,LocalTime end,
                        BigDecimal averagePerPerson,Integer pointOrder) {}
    public record Schedule(boolean feasible,List<Block> blocks,List<String> warnings) {
        public int mealCount() {return (int)blocks.stream().filter(b->b.meal()!=null).count();}
    }
    public record Day(Long dayId,LocalDate date,long profileVersion,Schedule schedule) {}
    public record Slot(int order,String type,int start,int end,String incomingMode,int incomingMinutes,boolean venueVerified) {
        public Slot(int order,String type,int start,int end,String incomingMode,int incomingMinutes) {
            this(order,type,start,end,incomingMode,incomingMinutes,false);
        }
    }
    private record Busy(int start,int end) {}

    public static List<Day> read(String json) {
        return json==null?List.of():JSON.readValue(json,new tools.jackson.core.type.TypeReference<List<Day>>(){});
    }
    public static String write(List<Day> days) {return JSON.writeValueAsString(days);}
    public static int minute(LocalTime t) {return t.toSecondOfDay()/60;}
    private static LocalTime time(int minute) {return LocalTime.ofSecondOfDay(minute*60L);}

    public static FamilyRules.Limits family(RouteGenerationRequest r) {
        var settings=r.constraints().dailyPlanning();
        return settings==null?null:r.plannerProfile().parameters().family().forChildren(settings.children());
    }
    public static int restAfterWalk(FamilyRules.Limits limits,String mode) {
        return limits!=null && "WALK".equals(mode)?limits.restMinutes():0;
    }
    public static int visitDuration(RouteGenerationRequest r,String type,int ordinaryDuration) {
        var limits=family(r);
        return limits!=null && "WALK".equals(type)?Math.min(ordinaryDuration,limits.maxContinuousWalkMinutes()):ordinaryDuration;
    }

    /** Проверяем реальную последовательность: путь, отдых после ходьбы, посещение, отдых, возврат.
     * Пауза после каждого пешего сегмента консервативна: не предполагаем, что посещение само по себе отдых.
     */
    public static Schedule evaluate(DailyPlanningSettings settings,FamilyRules.Limits family,int dayStart,int dayEnd,
                                    List<Slot> slots,String exitMode,int exitMinutes) {
        if(settings==null) return new Schedule(true,List.of(),List.of());
        if(dayStart<0 || dayEnd>=1440 || dayStart>=dayEnd) return invalid();
        if(family!=null && slots.size()>family.maxVisits()) return invalid();
        List<Busy> busy=new ArrayList<>();
        List<Block> blocks=new ArrayList<>();
        int cursor=dayStart;
        for(Slot slot:slots) {
            int before=restAfterWalk(family,slot.incomingMode());
            int after=restAfterWalk(family,slot.type());
            int arrival=slot.start()-before,leave=arrival-slot.incomingMinutes();
            if(slot.incomingMinutes()<0 || slot.end()<=slot.start() || leave<cursor || slot.end()+after>dayEnd
                    || (family!=null && (("WALK".equals(slot.incomingMode()) && slot.incomingMinutes()>family.maxContinuousWalkMinutes())
                        || ("WALK".equals(slot.type()) && slot.end()-slot.start()>family.maxContinuousWalkMinutes())))) return invalid();
            busy.add(new Busy(leave,slot.end()+after));
            if(before>0) blocks.add(rest(arrival,slot.start()));
            if(after>0) blocks.add(rest(slot.end(),slot.end()+after));
            cursor=slot.end()+after;
        }
        if(!slots.isEmpty()) {
            int afterExit=restAfterWalk(family,exitMode);
            if(exitMinutes<0 || cursor+exitMinutes+afterExit>dayEnd
                    || (family!=null && "WALK".equals(exitMode) && exitMinutes>family.maxContinuousWalkMinutes())) return invalid();
            busy.add(new Busy(cursor,cursor+exitMinutes+afterExit));
            if(afterExit>0) blocks.add(rest(cursor+exitMinutes,cursor+exitMinutes+afterExit));
        }

        List<String> warnings=new ArrayList<>();
        if(settings.children().stream().anyMatch(c->c.age()==null)) warnings.add("CHILD_AGE_UNKNOWN: применён щадящий профиль");
        if(!settings.children().isEmpty()) warnings.add("CHILD_ACCESS_UNVERIFIED: возрастной допуск объектов требует проверки");
        Set<Integer> assigned=new HashSet<>();
        for(var meal:settings.meals().stream().sorted(Comparator.comparing(DailyPlanningSettings.Meal::windowStart)).toList()) {
            if(meal.mode()==DailyPlanningSettings.MealMode.SKIP) continue;
            int lo=Math.max(dayStart,minute(meal.windowStart())),hi=Math.min(dayEnd,minute(meal.windowEnd()));
            if(meal.mode()==DailyPlanningSettings.MealMode.VENUE && (meal.preferences()==null || meal.preferences().isBlank())) {
                var venue=slots.stream().filter(s->"FOOD".equals(s.type()) && s.venueVerified() && !assigned.contains(s.order())
                        && s.start()>=lo && s.end()<=hi && s.end()-s.start()>=meal.durationMinutes()).findFirst().orElse(null);
                if(venue!=null) {
                    assigned.add(venue.order());
                    blocks.add(new Block(Kind.MEAL_VENUE,meal.kind(),time(venue.start()),time(venue.end()),meal.averagePerPerson(),venue.order()));
                    continue;
                }
            }
            int start=lo;
            for(Busy b:busy.stream().sorted(Comparator.comparingInt(Busy::start)).toList()) {
                if(b.end()<=start) continue;
                if(start+meal.durationMinutes()<=b.start()) break;
                start=Math.max(start,b.end());
            }
            if(start+meal.durationMinutes()>hi) {
                warnings.add("MEAL_NOT_PLANNED: "+meal.kind());
                continue;
            }
            int end=start+meal.durationMinutes();
            blocks.add(new Block(Kind.MEAL_BREAK,meal.kind(),time(start),time(end),meal.averagePerPerson(),null));
            busy.add(new Busy(start,end));
            if(meal.mode()==DailyPlanningSettings.MealMode.VENUE) warnings.add((meal.preferences()!=null && !meal.preferences().isBlank()
                    ?"MEAL_PREFERENCES_UNVERIFIED: ":"MEAL_VENUE_UNAVAILABLE: ")+meal.kind()+", оставлен перерыв");
        }
        blocks.sort(Comparator.comparing(Block::start).thenComparing(Block::kind));
        return new Schedule(true,List.copyOf(blocks),List.copyOf(warnings));
    }
    private static Block rest(int start,int end) {return new Block(Kind.REST,null,time(start),time(end),null,null);}
    private static Schedule invalid() {return new Schedule(false,List.of(),List.of("FAMILY_WINDOW_CONFLICT"));}

    /** Валидация хранимого расписания и частичных замен использует тот же расчёт. */
    public static Schedule fromPoints(RouteGenerationRequest r,LocalDate date,List<RoutePoint> points) {
        if(r.constraints().dailyPlanning()==null) return new Schedule(true,List.of(),List.of());
        List<Slot> slots=new ArrayList<>();
        var origin=r.constraints().origin(date,r.startDate(),r.latitude(),r.longitude());
        var destination=r.constraints().destination(date,r.endDate());
        for(int i=0;i<points.size();i++) {
            var p=points.get(i);
            if(p.getLatitude()==null || p.getLongitude()==null || p.getStartTime()==null || p.getEndTime()==null || p.getType()==null) return invalid();
            var inbound=i==0?BoundaryLegs.estimate(origin,p.getLatitude(),p.getLongitude(),r.preferences()):null;
            if(i>0 && (p.getTransportMode()==null || p.getTransportMinutes()==null)) return invalid();
            slots.add(new Slot(i+1,p.getType().name(),minute(p.getStartTime()),minute(p.getEndTime()),
                    i==0?inbound.mode():p.getTransportMode().name(),i==0?inbound.minutes():p.getTransportMinutes(),
                    p.getDgisId()!=null && p.getCatalogVerifiedAt()!=null && p.isOpeningHoursChecked()));
        }
        var last=points.isEmpty()?null:points.getLast();
        var exit=last==null?new BoundaryLegs.Estimate(null,0,0):BoundaryLegs.estimate(destination,last.getLatitude(),last.getLongitude(),r.preferences());
        return evaluate(r.constraints().dailyPlanning(),family(r),r.constraints().start(date,r.startDate()),
                r.constraints().end(date,r.endDate()),slots,exit.mode(),exit.minutes());
    }
}
