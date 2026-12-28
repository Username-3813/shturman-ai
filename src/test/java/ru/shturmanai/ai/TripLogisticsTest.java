package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.service.BudgetMath;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TripLogisticsTest {
    private static final LocalDate DATE=LocalDate.of(2027,5,10);
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final ServerRulesRouteBuilder planner=new ServerRulesRouteBuilder();
    private final AiRouteValidator validator=new AiRouteValidator(JSON,25);

    private TripLogistics.Position pos(String lat,String label) {
        return new TripLogistics.Position(new BigDecimal(lat),new BigDecimal("49.10"),label);
    }
    private TripLogistics.Endpoint endpoint(String lat,int reserve) {
        return new TripLogistics.Endpoint(pos(lat,"Частный адрес"),reserve);
    }
    private RouteGenerationRequest request(TripLogistics logistics,LocalTime arrival,LocalTime departure,List<String> required) {
        return new RouteGenerationRequest(1L,"Казань",new BigDecimal("55.79"),new BigDecimal("49.10"),
                "Europe/Moscow",DATE,DATE,BigDecimal.TEN,1,1,0,"RUB",List.of("музей"),
                new RoutePreferences(Pace.MODERATE,false,10,"WALK",null),false,null,
                new PlanningConstraints(arrival,departure,required,false,logistics));
    }
    private CatalogPlace museum() {
        return new CatalogPlace("m","Музей","Адрес музея",new BigDecimal("55.790000"),new BigDecimal("49.100000"),
                null,null,List.of("Музеи"),List.of(),"branch");
    }

    @Test
    void overnightRangesAndExplicitEndpointPriority() {
        var a=pos("55.78","А"); var b=pos("55.80","Б");
        var stay=new TripLogistics.Stay(DATE,DATE.plusDays(1),a,true,true);
        var stay2=new TripLogistics.Stay(DATE.plusDays(1),DATE.plusDays(2),b,true,false);
        var logistics=new TripLogistics(endpoint("55.77",25),endpoint("55.76",60),List.of(stay,stay2));
        logistics.validateDates(DATE,DATE.plusDays(2));
        assertEquals(logistics.arrival().position(),logistics.origin(DATE,DATE));
        assertEquals(a,logistics.destination(DATE,DATE.plusDays(2)));
        assertEquals(a,logistics.origin(DATE.plusDays(1),DATE));
        assertNull(logistics.destination(DATE.plusDays(1),DATE.plusDays(2)));
        assertEquals(b,logistics.origin(DATE.plusDays(2),DATE));
        assertEquals(logistics.departure().position(),logistics.destination(DATE.plusDays(2),DATE.plusDays(2)));
    }

    @Test
    void invalidRangesCoordinatesAndReservesRejected() {
        assertThrows(IllegalArgumentException.class,()->pos("91","invalid"));
        assertThrows(IllegalArgumentException.class,()->endpoint("55.79",361));
        var s=new TripLogistics.Stay(DATE,DATE.plusDays(2),pos("55.79",null),false,true);
        assertThrows(IllegalArgumentException.class,()->new TripLogistics(null,null,List.of(s,s)).validateDates(DATE,DATE.plusDays(2)));
        assertThrows(IllegalArgumentException.class,()->new TripLogistics(null,null,List.of(s)).validateDates(DATE,DATE.plusDays(1)));
    }

    @Test
    void bothReservesApplyToOneDayAndNoOvernightWrapping() {
        var logistics=new TripLogistics(endpoint("55.79",30),endpoint("55.79",60),List.of());
        var r=request(logistics,LocalTime.of(10,0),LocalTime.of(17,0),List.of());
        assertEquals(630,r.constraints().start(DATE,DATE));
        assertEquals(960,r.constraints().end(DATE,DATE));
        r.constraints().validateWindow(DATE,DATE);
        assertThrows(IllegalArgumentException.class,()->request(logistics,LocalTime.of(23,30),LocalTime.of(17,0),List.of()).constraints().validateWindow(DATE,DATE));
        assertThrows(IllegalArgumentException.class,()->request(logistics,null,LocalTime.of(17,0),List.of()).constraints().validateWindow(DATE,DATE));
    }

    @Test
    void outgoingLegCannotBeDroppedToFitRequiredVisit() {
        var p=museum();
        var logistics=new TripLogistics(endpoint("55.78",0),endpoint("55.78",0),List.of());
        var impossible=request(logistics,LocalTime.of(10,0),LocalTime.of(11,45),List.of("m"));
        assertThrows(AiResponseException.class,()->planner.build(impossible,List.of(p)));
        var possible=request(logistics,LocalTime.of(10,0),LocalTime.of(13,0),List.of("m"));
        String raw=planner.build(possible,List.of(p));
        var route=validator.validateCatalog(raw,possible,CatalogCandidates.index(List.of(p)));
        var point=route.days().getFirst().points().getFirst();
        assertTrue(point.start().isAfter(LocalTime.of(10,0)));
        assertTrue(point.end().isBefore(LocalTime.of(13,0)));
    }

    @Test
    void partialReplacementCannotBreakDepartureLeg() {
        var logistics=new TripLogistics(null,endpoint("55.79",0),List.of());
        var r=request(logistics,null,LocalTime.of(12,0),List.of());
        var old=new ru.shturmanai.entity.RoutePoint();
        old.setId(1L);old.setDgisId("old");old.setCatalogVerifiedAt(DATE.minusDays(1).atStartOfDay());
        old.setSource(ru.shturmanai.entity.PointSource.AI);
        old.setLatitude(new BigDecimal("55.79"));old.setLongitude(new BigDecimal("49.10"));
        old.setStartTime(LocalTime.of(10,0));old.setEndTime(LocalTime.of(11,30));old.setOrderIndex(1);
        var far=new CatalogPlace("far","Музей","Адрес",new BigDecimal("55.81"),new BigDecimal("49.10"),
                null,null,List.of("Музеи"),List.of(),"branch");
        var partial=new PartialRoutePlanner();
        assertNull(partial.planDay(r,DATE,List.of(old),List.of(far),new HashSet<>(),DATE.minusDays(1).atStartOfDay()).getFirst().replacement());
        assertEquals("m",partial.planDay(r,DATE,List.of(old),List.of(museum()),new HashSet<>(),DATE.minusDays(1).atStartOfDay()).getFirst().replacement().externalId());
    }

    @Test
    void validatorRejectsTamperedLastVisitIfReturnWouldNotFit() {
        var logistics=new TripLogistics(null,endpoint("55.78",0),List.of());
        var r=request(logistics,null,LocalTime.of(12,0),List.of("m"));
        var p=museum();
        String raw=planner.build(r,List.of(p));
        // Construct a correctly timed 90-minute visit, but without a return reserve.
        var node=JSON.readTree(raw).deepCopy();
        var point=(tools.jackson.databind.node.ObjectNode)node.get("days").get(0).get("points").get(0);
        point.put("startTime","10:30");point.put("endTime","12:00");
        assertThrows(AiResponseException.class,()->validator.validateCatalog(JSON.writeValueAsString(node),r,CatalogCandidates.index(List.of(p))));
    }

    @Test
    void explicitMissingOriginOmitsTransferAndRecordsWarning() {
        var p=museum();var r=request(TripLogistics.EMPTY,LocalTime.of(10,0),LocalTime.of(12,0),List.of("m"));
        String raw=planner.build(r,List.of(p));
        assertTrue(raw.contains("ORIGIN_NOT_SET"));
        var route=validator.validateCatalog(raw,r,CatalogCandidates.index(List.of(p)));
        assertEquals(LocalTime.of(10,0),route.days().getFirst().points().getFirst().start());
    }

    @Test
    void privateLabelsNotInJobSnapshotPromptOrEntityJson() {
        var l=new TripLogistics(endpoint("55.79",0),null,List.of());
        var r=request(l,LocalTime.of(10,0),null,List.of());
        String snapshot=JSON.writeValueAsString(r);
        assertFalse(snapshot.contains("Частный адрес"));
        assertFalse(new RoutePromptBuilder().userPrompt(r,List.of(museum())).contains("Частный адрес"));
        assertFalse(new RoutePromptBuilder().userPrompt(r,List.of(museum())).contains("logistics"));
        var stored=JSON.readValue(snapshot,RouteGenerationRequest.class);
        assertEquals(r.constraints(),stored.constraints());
        var trip=new Trip();trip.setLogistics(l.toJson());
        assertFalse(JSON.writeValueAsString(trip).contains("Частный адрес"));
        assertEquals(l,TripLogistics.read(trip.getLogistics()));
    }

    @Test
    void boundaryCostsRemainUnknownAndNoPrivateLabelsInBudget() {
        var l=new TripLogistics(endpoint("55.79",0),endpoint("55.79",0),List.of());
        var trip=new Trip();trip.setStartDate(DATE);trip.setEndDate(DATE);trip.setLogistics(l.toJson());
        var budget=BudgetMath.calculate(trip,List.of(),List.of(),Map.of());
        assertEquals(2,budget.unknownParts());assertFalse(budget.forecastComplete());
        assertEquals(2,budget.categories().get(ru.shturmanai.entity.BudgetCategory.TRANSPORT).unknownParts());
        assertFalse(JSON.writeValueAsString(budget).contains("Частный адрес"));
    }
}
