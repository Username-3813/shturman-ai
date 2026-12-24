package ru.shturmanai.ai;

import ru.shturmanai.exception.BadRequestException;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalTime;
import java.util.*;

/** Личная память: только структурированные предпочтения, без произвольного текста и персональных идентификаторов. */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record TravelerPreferences(List<Category> favoriteCategories,List<Category> dislikedCategories,
        Pace pace,TransportPreference transportPreference,Integer maxDailyWalkingKm,Integer maxContinuousWalkingMinutes,
        LocalTime preferredDayStart,LocalTime preferredDayEnd,List<FoodPreference> foodPreferences,
        SpendingLevel spendingLevel,Boolean preferFreeEvents) {

    public enum Category {
        HISTORY("история"), MUSEUMS("музеи"), ARCHITECTURE("архитектура"), NATURE("природа"),
        PARKS("парки"), ART("искусство"), FAMILY("семейные развлечения"), FOOD("местная кухня"),
        EVENTS("мероприятия"), SHOPPING("торговые центры"), ACTIVE_RECREATION("активный отдых"),
        WALKS("прогулки"), SCIENCE("наука и техника");
        private final String label;
        Category(String label) { this.label=label; }
        public String label() { return label; }
    }
    public enum TransportPreference { WALK, PUBLIC_TRANSPORT, TAXI, CARSHARING, COMBINED }
    public enum FoodPreference { LOCAL_CUISINE, VEGETARIAN, CAFES, QUICK_MEALS, HOME_STYLE }
    public enum SpendingLevel { ECONOMY, MODERATE, COMFORT }

    public TravelerPreferences validated() {
        var favorite=checked(favoriteCategories,8,"favoriteCategories");
        var disliked=checked(dislikedCategories,8,"dislikedCategories");
        if(favorite.stream().anyMatch(disliked::contains))
            throw new BadRequestException("Категория не может одновременно нравиться и не нравиться");
        var food=checked(foodPreferences,5,"foodPreferences");
        if(pace!=null && (pace!=Pace.SLOW && pace!=Pace.MODERATE && pace!=Pace.INTENSE))
            throw new BadRequestException("Темп профиля: SLOW, MODERATE или INTENSE");
        range(maxDailyWalkingKm,1,50,"maxDailyWalkingKm");
        range(maxContinuousWalkingMinutes,5,240,"maxContinuousWalkingMinutes");
        checkTime(preferredDayStart);checkTime(preferredDayEnd);
        if(preferredDayStart!=null && preferredDayEnd!=null && !preferredDayStart.isBefore(preferredDayEnd))
            throw new BadRequestException("Предпочтительное начало дня должно быть раньше окончания");
        return new TravelerPreferences(favorite,disliked,pace,transportPreference,maxDailyWalkingKm,
                maxContinuousWalkingMinutes,preferredDayStart,preferredDayEnd,food,spendingLevel,preferFreeEvents);
    }

    private static <T> List<T> checked(List<T> values,int max,String field) {
        if(values==null) return List.of();
        if(values.size()>max || values.stream().anyMatch(Objects::isNull) || new HashSet<>(values).size()!=values.size())
            throw new BadRequestException(field+": максимум "+max+" уникальных значений без null");
        return List.copyOf(values);
    }
    private static void range(Integer value,int min,int max,String field) {
        if(value!=null && (value<min || value>max)) throw new BadRequestException(field+": от "+min+" до "+max);
    }
    private static void checkTime(LocalTime time) {
        if(time!=null && (time.getSecond()!=0 || time.getNano()!=0)) throw new BadRequestException("Время указывается с точностью до минуты");
    }

    public List<String> favoriteLabels() {
        return favoriteCategories==null?List.of():favoriteCategories.stream().map(Category::label).toList();
    }

    /** Модель отбора получает только признаки, относящиеся к выбору мест. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record RouteHints(List<Category> favoriteCategories,List<Category> dislikedCategories,Boolean preferFreeEvents) {}
    public RouteHints routeHints(List<String> explicitInterests) {
        return new RouteHints(explicitInterests==null || explicitInterests.isEmpty()?favoriteCategories:List.of(),
                dislikedCategories,preferFreeEvents);
    }
}
