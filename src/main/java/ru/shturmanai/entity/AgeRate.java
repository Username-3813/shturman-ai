package ru.shturmanai.entity;

import java.math.BigDecimal;
import java.util.*;

public record AgeRate(int minAge,int maxAge,BigDecimal amount) {
    public AgeRate {
        if(minAge<0 || maxAge>17 || minAge>maxAge || amount==null || amount.signum()<0
                || amount.compareTo(new BigDecimal("1000000000"))>=0 || amount.scale()>2)
            throw new IllegalArgumentException("Некорректная возрастная ставка");
    }
    public static List<AgeRate> checked(List<AgeRate> rates) {
        if(rates==null || rates.isEmpty()) return List.of();
        if(rates.size()>18 || rates.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("Некорректный набор ставок");
        var sorted=rates.stream().sorted(Comparator.comparingInt(AgeRate::minAge)).toList();
        for(int i=1;i<sorted.size();i++) if(sorted.get(i).minAge()<=sorted.get(i-1).maxAge())
            throw new IllegalArgumentException("Возрастные ставки не должны пересекаться");
        return sorted;
    }
    public boolean covers(Integer age) {return age!=null && age>=minAge && age<=maxAge;}
}
