package ru.shturmanai.ai;

import ru.shturmanai.integration.weather.WeatherForecast;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record RouteGenerationRequest(
        Long tripId,
        String city,
        BigDecimal latitude,
        BigDecimal longitude,
        String timezone,
        LocalDate startDate,
        LocalDate endDate,
        BigDecimal budget,
        int peopleCount,
        int adultsCount,
        int childrenCount,
        String currency,
        List<String> interests,
        RoutePreferences preferences,
        boolean regenerate,
        WeatherForecast weather,
        PlanningConstraints constraints,
        PartialScope partial,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean useTravelerProfile,
        @com.fasterxml.jackson.annotation.JsonIgnore
        GroupTravelInterests groupInterests
) {
    public RouteGenerationRequest {
        if (constraints == null) constraints = PlanningConstraints.DEFAULT;
        if (groupInterests == null) groupInterests = GroupTravelInterests.EMPTY;
    }

    public record PartialScope(List<Long> dayIds, ApprovedWeatherRebuild approvedWeather) {
        public PartialScope { dayIds = List.copyOf(dayIds); }
        public PartialScope(List<Long> dayIds) { this(dayIds, null); }
    }

    public RouteGenerationRequest(Long tripId, String city, BigDecimal latitude, BigDecimal longitude,
                                  String timezone, LocalDate startDate, LocalDate endDate, BigDecimal budget,
                                  int peopleCount, int adultsCount, int childrenCount, String currency,
                                  List<String> interests, RoutePreferences preferences, boolean regenerate,
                                  WeatherForecast weather) {
        this(tripId, city, latitude, longitude, timezone, startDate, endDate, budget, peopleCount,
                adultsCount, childrenCount, currency, interests, preferences, regenerate, weather, PlanningConstraints.DEFAULT, null);
    }

    public RouteGenerationRequest(Long tripId, String city, BigDecimal latitude, BigDecimal longitude,
                                  String timezone, LocalDate startDate, LocalDate endDate, BigDecimal budget,
                                  int peopleCount, int adultsCount, int childrenCount, String currency,
                                  List<String> interests, RoutePreferences preferences, boolean regenerate,
                                  WeatherForecast weather, PlanningConstraints constraints) {
        this(tripId, city, latitude, longitude, timezone, startDate, endDate, budget, peopleCount,
                adultsCount, childrenCount, currency, interests, preferences, regenerate, weather, constraints, null);
    }

    public RouteGenerationRequest(Long tripId, String city, BigDecimal latitude, BigDecimal longitude,
                                  String timezone, LocalDate startDate, LocalDate endDate, BigDecimal budget,
                                  int peopleCount, int adultsCount, int childrenCount, String currency,
                                  List<String> interests, RoutePreferences preferences, boolean regenerate,
                                  WeatherForecast weather, PlanningConstraints constraints,PartialScope partial) {
        this(tripId,city,latitude,longitude,timezone,startDate,endDate,budget,peopleCount,adultsCount,childrenCount,
                currency,interests,preferences,regenerate,weather,constraints,partial,null);
    }

    public RouteGenerationRequest(Long tripId,String city,BigDecimal latitude,BigDecimal longitude,
                                  String timezone,LocalDate startDate,LocalDate endDate,BigDecimal budget,
                                  int peopleCount,int adultsCount,int childrenCount,String currency,
                                  List<String> interests,RoutePreferences preferences,boolean regenerate,
                                  WeatherForecast weather,PlanningConstraints constraints,PartialScope partial,Boolean useTravelerProfile) {
        this(tripId,city,latitude,longitude,timezone,startDate,endDate,budget,peopleCount,adultsCount,childrenCount,
                currency,interests,preferences,regenerate,weather,constraints,partial,useTravelerProfile,null);
    }

    /** Только in-memory; сериализация payload игнорирует групповые предпочтения. */
    public RouteGenerationRequest withGroupInterests(GroupTravelInterests group) {
        return new RouteGenerationRequest(tripId,city,latitude,longitude,timezone,startDate,endDate,budget,peopleCount,
                adultsCount,childrenCount,currency,interests,preferences,regenerate,weather,constraints,partial,useTravelerProfile,group);
    }

    /** Только разрешение на попытку чтения. Содержимое памяти в payload не сохраняется. */
    public RouteGenerationRequest withTravelerProfileUsage(Boolean requested) {
        return new RouteGenerationRequest(tripId,city,latitude,longitude,timezone,startDate,endDate,
                budget,peopleCount,adultsCount,childrenCount,currency,interests,preferences,regenerate,
                weather,constraints,partial,Boolean.TRUE.equals(requested)?true:null,groupInterests);
    }

    public RouteGenerationRequest withPartial(PartialScope scope) {
        return new RouteGenerationRequest(tripId, city, latitude, longitude, timezone, startDate, endDate,
                budget, peopleCount, adultsCount, childrenCount, currency, interests, preferences, regenerate,
                weather, constraints, scope,useTravelerProfile,groupInterests);
    }

    public RouteGenerationRequest withWeather(WeatherForecast forecast) {
        return new RouteGenerationRequest(tripId, city, latitude, longitude, timezone, startDate, endDate,
                budget, peopleCount, adultsCount, childrenCount, currency, interests, preferences, regenerate, forecast, constraints, partial,useTravelerProfile,groupInterests);
    }
}
