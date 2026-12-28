package ru.shturmanai.ai;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;

/** Возраст в полных годах на дату начала. Имена, даты рождения и диагнозы не собираются. */
public record DailyPlanningSettings(List<Child> children,List<Meal> meals) {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    public DailyPlanningSettings {
        children=children==null?List.of():List.copyOf(children);
        meals=meals==null?List.of():List.copyOf(meals);
        if(children.size()>19 || meals.size()>3) throw new IllegalArgumentException("Некорректное число детей или приёмов пищи");
        var kinds=EnumSet.noneOf(MealKind.class);
        for(Meal meal:meals) if(!kinds.add(meal.kind())) throw new IllegalArgumentException("Повтор приёма пищи");
        var active=meals.stream().filter(m->m.mode()!=MealMode.SKIP).sorted(Comparator.comparing(Meal::windowStart)).toList();
        for(int i=1;i<active.size();i++) if(active.get(i).windowStart().isBefore(active.get(i-1).windowEnd()))
            throw new IllegalArgumentException("Окна приёмов пищи не должны пересекаться");
    }
    public record Child(Integer age) {
        public Child { if(age!=null && (age<0 || age>17)) throw new IllegalArgumentException("Возраст ребёнка от 0 до 17 или null"); }
    }
    public enum MealKind { BREAKFAST,LUNCH,DINNER }
    public enum MealMode { VENUE,BREAK,SKIP }
    public record Meal(MealKind kind,MealMode mode,LocalTime windowStart,LocalTime windowEnd,
                       int durationMinutes,BigDecimal averagePerPerson,String preferences) {
        public Meal {
            if(kind==null || mode==null || windowStart==null || windowEnd==null
                    || windowStart.getSecond()!=0 || windowStart.getNano()!=0 || windowEnd.getSecond()!=0 || windowEnd.getNano()!=0
                    || !windowEnd.isAfter(windowStart) || durationMinutes<10 || durationMinutes>180
                    || java.time.Duration.between(windowStart,windowEnd).toMinutes()<durationMinutes)
                throw new IllegalArgumentException("Некорректное окно питания");
            if(averagePerPerson!=null && (averagePerPerson.signum()<0 || averagePerPerson.compareTo(new BigDecimal("100000"))>0 || averagePerPerson.scale()>2))
                throw new IllegalArgumentException("Средний чек от 0 до 100000 RUB");
            if(preferences!=null && preferences.length()>300) throw new IllegalArgumentException("Пожелания не длиннее 300 символов");
        }
    }
    /** Предложение формы, не включает перерывы автоматически для старых поездок. */
    public static DailyPlanningSettings defaults(int count) {
        return new DailyPlanningSettings(java.util.stream.IntStream.range(0,count).mapToObj(i->new Child(null)).toList(),
                List.of(new Meal(MealKind.BREAKFAST,MealMode.BREAK,LocalTime.of(8,0),LocalTime.of(10,0),30,null,null),
                        new Meal(MealKind.LUNCH,MealMode.BREAK,LocalTime.of(12,0),LocalTime.of(15,0),60,null,null),
                        new Meal(MealKind.DINNER,MealMode.BREAK,LocalTime.of(18,0),LocalTime.of(21,0),60,null,null)));
    }
    public void validateChildren(int count) {
        if(children.size()!=count) throw new IllegalArgumentException("Число записей о возрасте должно совпадать с childrenCount");
    }
    public DailyPlanningSettings snapshot() {
        return this; // private snapshot, the external AI prompt never serializes this object
    }
    public static DailyPlanningSettings read(String json) {return json==null?null:JSON.readValue(json,DailyPlanningSettings.class);}
    public String toJson() {return JSON.writeValueAsString(this);}
}
