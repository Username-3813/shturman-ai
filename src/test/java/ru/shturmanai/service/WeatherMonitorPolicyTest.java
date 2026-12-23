package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import ru.shturmanai.dto.response.WeatherRebuildPreviewResponse.Risk;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.BadRequestException;

import java.time.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WeatherMonitorPolicyTest {
    private static final WeatherMonitorPolicy.Cadence CADENCE=new WeatherMonitorPolicy.Cadence(48,6,8,4);
    private Trip farEast() {
        var trip=new Trip();
        trip.setCityTimezone("Asia/Vladivostok");
        trip.setStartDate(LocalDate.of(2027,5,10));
        trip.setEndDate(LocalDate.of(2027,5,12));
        trip.setArrivalTime(LocalTime.of(12,0));
        trip.setDepartureTime(LocalTime.of(17,30));
        return trip;
    }

    @Test
    void arrivalAndDepartureAreCityLocalNotJvmTimezone() {
        var trip=farEast();
        assertEquals(Instant.parse("2027-05-10T02:00:00Z"),WeatherMonitorPolicy.arrival(trip));
        assertEquals(Instant.parse("2027-05-12T07:30:00Z"),WeatherMonitorPolicy.departure(trip));
        trip.setArrivalTime(null); trip.setDepartureTime(null);
        assertEquals(Instant.parse("2027-05-09T14:00:00Z"),WeatherMonitorPolicy.arrival(trip));
        assertEquals(Instant.parse("2027-05-12T14:00:00Z"),WeatherMonitorPolicy.departure(trip));
    }

    @Test
    void beforeArrivalSuccessfulCheckWaitsUntilArrivalButFailedCheckRetriesWithinSixHours() {
        var trip=farEast();
        Instant before=WeatherMonitorPolicy.arrival(trip).minus(Duration.ofHours(48));
        assertEquals(WeatherMonitorPolicy.arrival(trip),WeatherMonitorPolicy.next(trip,before,before,CADENCE,true));
        assertEquals(before.plus(Duration.ofHours(6)),WeatherMonitorPolicy.next(trip,before,before,CADENCE,false));
        Instant near=WeatherMonitorPolicy.arrival(trip).minusSeconds(1);
        assertEquals(WeatherMonitorPolicy.arrival(trip),WeatherMonitorPolicy.next(trip,near,near,CADENCE,false));
    }

    @Test
    void whileTravellingNextCheckAccountsForAgeOfReusedForecast() {
        var trip=farEast();
        Instant now=WeatherMonitorPolicy.arrival(trip).plusSeconds(3600);
        assertEquals(now.plusSeconds(21600),WeatherMonitorPolicy.next(trip,now,now,CADENCE,true));
        assertEquals(now.plusSeconds(18000),WeatherMonitorPolicy.next(trip,now,now.minusSeconds(3600),CADENCE,true));
        assertEquals(now.plusSeconds(21600),WeatherMonitorPolicy.next(trip,now,now.minusSeconds(3600),CADENCE,false));
        assertEquals(now.plusSeconds(60),WeatherMonitorPolicy.next(trip,now,now.minusSeconds(21600),CADENCE,true));
    }

    @Test
    void stableAlertSignatureIgnoresOrderAndChangesWhenConditionsOrTimeChange() {
        var date=LocalDate.of(2027,5,10);
        var start=LocalTime.of(10,0);
        var end=LocalTime.of(11,0);
        var a=new Risk(1L,1L,date,"Парк","OUTDOOR",start,end,List.of("WIND","COLD"),false,false);
        var b=new Risk(1L,2L,date,"Площадь","OUTDOOR",start,end,List.of("WIND"),false,true);
        var aReordered=new Risk(1L,1L,date,"Парк","OUTDOOR",start,end,List.of("COLD","WIND"),true,false);
        assertEquals(WeatherMonitorStore.signature(List.of(a,b)),WeatherMonitorStore.signature(List.of(b,aReordered)));
        assertNotEquals(WeatherMonitorStore.signature(List.of(a,b)),WeatherMonitorStore.signature(List.of(a)));
        var moved=new Risk(1L,1L,date,"Парк","OUTDOOR",start.plusHours(1),end.plusHours(1),List.of("WIND","COLD"),false,false);
        assertNotEquals(WeatherMonitorStore.signature(List.of(a,b)),WeatherMonitorStore.signature(List.of(moved,b)));
    }

    @Test
    void opsRejectsInvalidLimitsAndRequiresReason() {
        WeatherMonitorPolicy.validateSetting("app.weather.monitor-enabled","true","Подтверждён бюджет");
        WeatherMonitorPolicy.validateSetting("app.weather.monitor-interval-hours","6","Тест");
        assertThrows(BadRequestException.class,()->WeatherMonitorPolicy.validateSetting("app.weather.monitor-interval-hours","0","Тест"));
        assertThrows(BadRequestException.class,()->WeatherMonitorPolicy.validateSetting("app.weather.monitor-user-checks-per-day","9999","Тест"));
        assertThrows(BadRequestException.class,()->WeatherMonitorPolicy.validateSetting("app.weather.monitor-enabled","true",""));
        assertThrows(BadRequestException.class,()->WeatherMonitorPolicy.validateSetting("app.weather.monitor-poll-ms","1","Тест"));
    }
    @Test
    void v25PayloadWithoutForecastTimestampStillReadsAndNewPayloadRoundTrips() {
        var mapper=tools.jackson.databind.json.JsonMapper.builder().build();
        var at=Instant.parse("2027-05-08T02:00:00Z");
        var response=new ru.shturmanai.dto.response.WeatherRebuildPreviewResponse(
                java.util.UUID.randomUUID(),1L,3L,at,at.plusSeconds(21600),true,List.of(),List.of(),List.of());
        var forecast=new ru.shturmanai.integration.weather.WeatherForecast("Open-Meteo",
                LocalDate.of(2027,5,10),LocalDate.of(2027,5,11),List.of(),"Asia/Vladivostok",List.of());
        var payload=new WeatherPreviewStore.Payload(response,List.of(),forecast,
                ru.shturmanai.ai.WeatherRiskEvaluator.Thresholds.DEFAULT,at);
        String json=mapper.writeValueAsString(payload);
        assertEquals(payload,mapper.readValue(json,WeatherPreviewStore.Payload.class));
        var legacy=(tools.jackson.databind.node.ObjectNode)mapper.readTree(json);
        legacy.remove("forecastAt");
        var old=mapper.readValue(legacy.toString(),WeatherPreviewStore.Payload.class);
        assertNull(old.forecastAt());
        assertEquals(response,old.response());
        var risk=new Risk(1L,2L,LocalDate.of(2027,5,10),"Парк","OUTDOOR",LocalTime.of(10,0),
                LocalTime.of(11,0),List.of("WIND"),false,false);
        assertEquals(List.of(risk),List.of(mapper.readValue(mapper.writeValueAsString(List.of(risk)),Risk[].class)));
    }
}
