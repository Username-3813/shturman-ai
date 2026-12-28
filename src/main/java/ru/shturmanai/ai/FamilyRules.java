package ru.shturmanai.ai;

import java.util.List;

/** Настраиваемый семейный раздел версионируемого профиля планировщика. */
public record FamilyRules(Limits under7,Limits age7To12,Limits age13To17) {
    public static final FamilyRules DEFAULT=new FamilyRules(new Limits(45,15,4),
            new Limits(60,15,6),new Limits(90,10,8));
    public FamilyRules {
        if(under7==null || age7To12==null || age13To17==null
                || !under7.stricterThan(age7To12) || !age7To12.stricterThan(age13To17))
            throw new IllegalArgumentException("Семейные ограничения должны следовать от младшей группы к старшей");
    }
    public record Limits(int maxContinuousWalkMinutes,int restMinutes,int maxVisits) {
        public Limits {
            if(maxContinuousWalkMinutes<15 || maxContinuousWalkMinutes>180
                    || restMinutes<5 || restMinutes>60 || maxVisits<1 || maxVisits>14)
                throw new IllegalArgumentException("Некорректный семейный профиль");
        }
        boolean stricterThan(Limits other) {
            return maxContinuousWalkMinutes<=other.maxContinuousWalkMinutes
                    && restMinutes>=other.restMinutes && maxVisits<=other.maxVisits;
        }
    }
    public Limits forChildren(List<DailyPlanningSettings.Child> children) {
        return children.stream().map(c->c.age()==null || c.age()<7?under7:c.age()<13?age7To12:age13To17)
                .reduce((a,b)->new Limits(Math.min(a.maxContinuousWalkMinutes(),b.maxContinuousWalkMinutes()),
                        Math.max(a.restMinutes(),b.restMinutes()),Math.min(a.maxVisits(),b.maxVisits()))).orElse(null);
    }
}
