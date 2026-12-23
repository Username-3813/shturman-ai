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
        PartialScope partial
) {
    public RouteGenerationRequest {
        if (constraints == null) constraints = PlanningConstraints.DEFAULT;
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

    public RouteGenerationRequest withPartial(PartialScope scope) {
        return new RouteGenerationRequest(tripId, city, latitude, longitude, timezone, startDate, endDate,
                budget, peopleCount, adultsCount, childrenCount, currency, interests, preferences, regenerate,
                weather, constraints, scope);
    }

    public RouteGenerationRequest withWeather(WeatherForecast forecast) {
        return new RouteGenerationRequest(tripId, city, latitude, longitude, timezone, startDate, endDate,
                budget, peopleCount, adultsCount, childrenCount, currency, interests, preferences, regenerate, forecast, constraints, partial);
    }
}
