package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.weather.WeatherForecast;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WeatherRiskEvaluatorTest {
    private final LocalDate day=LocalDate.of(2027,5,10);
    private final LocalDateTime before=day.minusDays(1).atStartOfDay();

    private RoutePoint point(PlaceExposure exposure) {
        var p=new RoutePoint();
        p.setExposure(exposure); p.setStartTime(LocalTime.of(10,30)); p.setEndTime(LocalTime.of(11,30));
        return p;
    }
    private WeatherForecast.HourForecast hour(int h, double rain, int probability, int wind, int code) {
        return new WeatherForecast.HourForecast(day.atTime(h,0),BigDecimal.valueOf(18),BigDecimal.valueOf(rain),
                probability,BigDecimal.valueOf(wind),code);
    }
    private WeatherRiskEvaluator evaluator(String zone, WeatherForecast.HourForecast... forecast) {
        return new WeatherRiskEvaluator(new WeatherForecast("Open-Meteo",day,day,List.of(),zone,List.of(forecast)),
                "Europe/Moscow",WeatherRiskEvaluator.Thresholds.DEFAULT);
    }

    @Test
    void rainBelongsToPrecedingHourNotFollowingHour() {
        var e=evaluator("Europe/Moscow",hour(10,5,90,10,0),hour(11,0,0,10,0),hour(12,0,0,10,0));
        var risk=e.assess(day,point(PlaceExposure.OUTDOOR),before);
        assertFalse(risk.adverse()); assertFalse(risk.incomplete());
        e=evaluator("Europe/Moscow",hour(10,0,0,10,0),hour(11,2,90,10,0),hour(12,0,0,10,0));
        risk=e.assess(day,point(PlaceExposure.OUTDOOR),before);
        assertTrue(risk.reasons().contains("PRECIPITATION"));
        assertTrue(risk.reasons().contains("PRECIPITATION_PROBABILITY"));
    }

    @Test
    void severeCodesAndWindAreRisksButIndoorVisitsAreNotReplaced() {
        var e=evaluator("Europe/Moscow",hour(10,0,0,10,0),hour(11,0,0,45,95),hour(12,0,0,10,0));
        assertTrue(e.assess(day,point(PlaceExposure.MIXED),before).reasons().containsAll(List.of("WIND","THUNDERSTORM")));
        assertFalse(e.assess(day,point(PlaceExposure.INDOOR),before).adverse());
        var visited=point(PlaceExposure.OUTDOOR); visited.setVisited(true);
        assertFalse(e.assess(day,visited,before).adverse());
    }

    @Test
    void missingHoursAndMismatchedTimezoneDoNotMeanGoodWeather() {
        var e=evaluator("Europe/Moscow",hour(10,0,0,10,0));
        assertTrue(e.assess(day,point(PlaceExposure.OUTDOOR),before).incomplete());
        e=evaluator("Asia/Vladivostok",hour(10,0,0,10,0),hour(11,5,99,50,95));
        assertFalse(e.available());
        assertTrue(e.assess(day,point(PlaceExposure.OUTDOOR),before).incomplete());
    }

    @Test
    void inProgressOutdoorVisitCanReceiveWarningButPastVisitDoesNot() {
        var e=evaluator("Europe/Moscow",hour(10,0,0,10,0),hour(11,5,90,10,0),hour(12,0,0,10,0));
        assertTrue(e.assess(day,point(PlaceExposure.OUTDOOR),day.atTime(10,45)).adverse());
        assertFalse(e.assess(day,point(PlaceExposure.OUTDOOR),day.atTime(12,0)).adverse());
    }

    private CatalogPlace place(String... rubrics) {
        return new CatalogPlace("x","Тест","Адрес",BigDecimal.valueOf(55.79),BigDecimal.valueOf(49.1),
                null,null,List.of(rubrics),List.of(),"branch");
    }

    @Test
    void exposureClassificationDoesNotAssumeUnknownOrOpenAirMuseumIsIndoor() {
        assertEquals(PlaceExposure.INDOOR,PlaceExposureClassifier.classify(place("Библиотеки")));
        assertEquals(PlaceExposure.OUTDOOR,PlaceExposureClassifier.classify(place("Парки")));
        assertEquals(PlaceExposure.MIXED,PlaceExposureClassifier.classify(place("Музеи под открытым небом")));
        assertEquals(PlaceExposure.MIXED,PlaceExposureClassifier.classify(place("Музеи","Парки")));
        assertEquals(PlaceExposure.UNKNOWN,PlaceExposureClassifier.classify(place("Достопримечательности")));
    }
    @Test
    void approvedSnapshotRoundTripsAndOnlyAllowsExactTarget() {
        var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var catalog=new CatalogPlace("library","Библиотека","Адрес",BigDecimal.valueOf(55.79),BigDecimal.valueOf(49.10),
                null,null,List.of("Библиотеки"),List.of(),"branch",
                new ru.shturmanai.integration.catalog.CatalogOpeningHours(Map.of(),Map.of(day,List.of(
                        new ru.shturmanai.integration.catalog.CatalogOpeningHours.Interval(0,1440))),null,null));
        var approved=new ApprovedWeatherRebuild(UUID.randomUUID(),Instant.now().plusSeconds(3600),
                List.of(new ApprovedWeatherRebuild.Replacement(1L,2L,"old",catalog,LocalTime.of(10,0),LocalTime.of(10,45))));
        var req=new RouteGenerationRequest(10L,"Казань",BigDecimal.valueOf(55.79),BigDecimal.valueOf(49.10),"Europe/Moscow",
                day,day.plusDays(1),BigDecimal.valueOf(10000),2,2,0,"RUB",List.of("музеи"),
                new RoutePreferences(Pace.MODERATE,false,10,"WALK",PacePolicy.MODERATE),true,null,PlanningConstraints.DEFAULT,
                new RouteGenerationRequest.PartialScope(List.of(1L),approved));
        var restored=json.readValue(json.writeValueAsString(req),RouteGenerationRequest.class);
        assertEquals(approved,restored.partial().approvedWeather());
        var p=point(PlaceExposure.OUTDOOR);
        p.setId(2L); p.setSource(PointSource.AI); p.setDgisId("old"); p.setCatalogVerifiedAt(before);
        p.setLatitude(req.latitude()); p.setLongitude(req.longitude()); p.setStartTime(LocalTime.of(10,0));
        p.setEndTime(LocalTime.of(11,0)); p.setOrderIndex(1);
        var planner=new PartialRoutePlanner();
        var visits=planner.planDay(restored,day,List.of(p),List.of(catalog),new HashSet<>(),before,Set.of(2L),Map.of(2L,"library"));
        assertEquals("library",visits.getFirst().replacement().externalId());
        assertEquals(LocalTime.of(10,45),visits.getFirst().end());
        var unchanged=planner.planDay(restored,day,List.of(p),List.of(catalog),new HashSet<>(),before,Set.of(3L),Map.of(3L,"library"));
        assertNull(unchanged.getFirst().replacement());
    }

}
