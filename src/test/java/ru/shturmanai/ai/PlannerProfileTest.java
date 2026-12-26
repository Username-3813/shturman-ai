package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.integration.catalog.CatalogPlace;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlannerProfileTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final ServerRulesRouteBuilder builder=new ServerRulesRouteBuilder();

    private PlannerProfile profile(PlannerProfile.Weights weights,int k,PlannerProfile.ReviewNormalization normalization) {
        var base=PlannerProfile.DEFAULT.parameters();
        return new PlannerProfile(2,new PlannerProfile.Parameters(weights,k,normalization,
                base.slow(),base.moderate(),base.intense()));
    }

    private RouteGenerationRequest request() {
        return new RouteGenerationRequest(10L,"Казань",new BigDecimal("55.790000"),new BigDecimal("49.100000"),
                "Europe/Moscow",LocalDate.of(2027,5,10),LocalDate.of(2027,5,10),
                BigDecimal.TEN,1,1,0,"RUB",List.of("музей"),new RoutePreferences(Pace.SLOW,false,10),false,null);
    }

    private CatalogPlace place(String id,String name,String lat,String rating,Integer reviews,String rubric) {
        return new CatalogPlace(id,name,"Адрес",new BigDecimal(lat),new BigDecimal("49.100000"),
                rating==null?null:new BigDecimal(rating),reviews,List.of(rubric),List.of(),"branch");
    }

    @Test
    void wholeProfileEnforcesWeightSumAndPaceBounds() {
        assertThrows(IllegalArgumentException.class,()->new PlannerProfile.Weights(30,15,10,15,10,10,5,4));
        assertThrows(IllegalArgumentException.class,()->new PlannerProfile.Weights(null,15,10,15,10,10,5,35));
        assertThrows(IllegalArgumentException.class,()->new PlannerProfile.Limits(15,10,30));
        assertThrows(IllegalArgumentException.class,()->profile(PlannerProfile.DEFAULT.parameters().weights(),0,
                PlannerProfile.ReviewNormalization.LOG_MAX));
    }

    @Test
    void changeWeightChangesActualFirstVisitAndIsStableAcrossInputOrder() {
        var museum=place("a","Музей","55.795000","4.0",20,"Музеи");
        var park=place("b","Парк","55.790000","5.0",500,"Парки");
        var interests=profile(new PlannerProfile.Weights(100,0,0,0,0,0,0,0),5,PlannerProfile.ReviewNormalization.LOG_MAX);
        var proximity=profile(new PlannerProfile.Weights(0,0,0,100,0,0,0,0),5,PlannerProfile.ReviewNormalization.LOG_MAX);
        var r1=request().withPlannerProfile(interests);
        var r2=request().withPlannerProfile(proximity);
        assertEquals("a",first(builder.build(r1,List.of(park,museum))));
        assertEquals("b",first(builder.build(r2,List.of(museum,park))));
        assertEquals(builder.build(r1,List.of(museum,park)),builder.build(r1,List.of(park,museum)));
    }

    @Test
    void lowReviewRatingIsSmoothedAndMissingRatingIsNotInvented() {
        var one=place("a","Музей А","55.790000","5",1,"Музеи");
        var reliable=place("b","Музей Б","55.790000","4.8",500,"Музеи");
        var missing=place("c","Музей В","55.790000",null,null,"Музеи");
        var rating=new PlannerProfile.Weights(0,100,0,0,0,0,0,0);
        var ranked=builder.rank(List.of(one,reliable,missing),request().withPlannerProfile(
                profile(rating,30,PlannerProfile.ReviewNormalization.LOG_MAX)));
        // Prior is 4.9: 5 from a single review is corrected toward it, not treated as 5.
        double smoothed=ranked.stream().filter(x->x.place().externalId().equals("a")).findFirst().orElseThrow().score();
        assertEquals((5+30*4.9)/31/5,smoothed,1e-10);
        var unknown=ranked.stream().filter(x->x.place().externalId().equals("c")).findFirst().orElseThrow();
        assertEquals(0.5,unknown.score(),1e-10);
        assertNull(unknown.place().rating());
        assertFalse(builder.explanation(request(),unknown.place(),ru.shturmanai.entity.SelectionMode.SERVER_RULES).contains("рейтинг 2ГИС"));
    }

    @Test
    void normalizationChangesReviewInfluenceAndMissingReviewsAreNeutral() {
        var modest=place("a","Музей А","55.790000","4",10,"Музеи");
        var popular=place("b","Музей Б","55.790000","4",1000,"Музеи");
        var unknown=place("c","Музей В","55.790000",null,null,"Музеи");
        var weights=new PlannerProfile.Weights(0,0,100,0,0,0,0,0);
        var linear=builder.rank(List.of(modest,popular,unknown),request().withPlannerProfile(
                profile(weights,5,PlannerProfile.ReviewNormalization.LINEAR_MAX)));
        var log=builder.rank(List.of(modest,popular,unknown),request().withPlannerProfile(
                profile(weights,5,PlannerProfile.ReviewNormalization.LOG_MAX)));
        double linearScore=linear.stream().filter(x->x.place().externalId().equals("a")).findFirst().orElseThrow().score();
        double logScore=log.stream().filter(x->x.place().externalId().equals("a")).findFirst().orElseThrow().score();
        assertEquals(0.01,linearScore,1e-10);
        assertTrue(logScore>linearScore);
        assertEquals(0.5,log.stream().filter(x->x.place().externalId().equals("c")).findFirst().orElseThrow().score(),1e-10);
    }

    @Test
    void profileSurvivesAllRequestCopiesAndOldPayloadRemainsReadable() {
        var base=PlannerProfile.DEFAULT.parameters();
        var changed=new PlannerProfile(9,new PlannerProfile.Parameters(base.weights(),11,base.reviewNormalization(),
                new PlannerProfile.Limits(4,25,25),base.moderate(),base.intense()));
        var snapshot=request().withPlannerProfile(changed).withWeather(null).withGroupInterests(GroupTravelInterests.EMPTY)
                .withTravelerProfileUsage(true).withPartial(new RouteGenerationRequest.PartialScope(List.of(1L)));
        var stored=JSON.readValue(JSON.writeValueAsString(snapshot),RouteGenerationRequest.class);
        assertEquals(changed,stored.plannerProfile());
        assertEquals(4,stored.preferences().pacePolicy().maxPointsPerDay());
        var legacy=JSON.valueToTree(request());
        ((tools.jackson.databind.node.ObjectNode)legacy).remove("plannerProfile");
        assertEquals(PlannerProfile.DEFAULT,JSON.readValue(legacy.toString(),RouteGenerationRequest.class).plannerProfile());
    }

    @Test
    void mandatoryPointOutranksWeightsAndBudgetUnknownDoesNotInventPrice() {
        var r=request();
        var required=new RouteGenerationRequest(r.tripId(),r.city(),r.latitude(),r.longitude(),r.timezone(),
                r.startDate(),r.endDate(),r.budget(),r.peopleCount(),r.adultsCount(),r.childrenCount(),r.currency(),
                r.interests(),r.preferences(),false,null,new PlanningConstraints(null,null,List.of("b"),false))
                .withPlannerProfile(profile(new PlannerProfile.Weights(100,0,0,0,0,0,0,0),5,PlannerProfile.ReviewNormalization.LOG_MAX));
        var museum=place("a","Музей","55.790000","5",500,"Музеи");
        var park=place("b","Парк","55.795000",null,null,"Парки");
        String raw=builder.build(required,List.of(museum,park));
        assertEquals("b",first(raw));
        assertFalse(raw.contains("costEstimate"));
        assertTrue(raw.contains("обязательное место"));
    }

    @Test
    void diversityWeightFavorsNewCategoryWithinDay() {
        var museum=place("a","Музей А","55.790000",null,null,"Музеи");
        var repeat=place("b","Музей Б","55.790000",null,null,"Музеи");
        var park=place("c","Парк","55.790000",null,null,"Парки");
        var r=request().withPlannerProfile(profile(new PlannerProfile.Weights(0,0,0,0,0,0,100,0),5,
                PlannerProfile.ReviewNormalization.LOG_MAX));
        var points=JSON.readTree(builder.build(r,List.of(repeat,park,museum))).path("days").get(0).path("points");
        assertEquals("a",points.get(0).path("dgisId").asString());
        assertEquals("c",points.get(1).path("dgisId").asString());
    }

    @Test
    void badWeatherIsASoftPreferenceNotAClosure() {
        var museum=place("b","Музей","55.790000",null,null,"Музеи");
        var park=place("a","Парк","55.790000",null,null,"Парки");
        var r=request().withPlannerProfile(profile(new PlannerProfile.Weights(0,0,0,0,0,0,0,100),5,
                PlannerProfile.ReviewNormalization.LOG_MAX));
        var day=new ru.shturmanai.integration.weather.WeatherForecast.DayForecast(r.startDate(),null,null,null,90,null,null,null);
        var forecast=new ru.shturmanai.integration.weather.WeatherForecast(r.city(),r.startDate(),r.endDate(),List.of(day));
        var scored=builder.rank(List.of(park,museum),r.withWeather(forecast));
        assertEquals("b",scored.getFirst().place().externalId());
        assertEquals(2,scored.size());
        assertEquals(0.5,builder.rank(List.of(park,museum),r).getFirst().score(),1e-10);
    }

    private String first(String raw) {return JSON.readTree(raw).path("days").get(0).path("points").get(0).path("dgisId").asString();}
}
