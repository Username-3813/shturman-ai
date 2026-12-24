package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.dto.request.*;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class TravelerPreferencesTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();

    static TravelerPreferences preferences() {
        return new TravelerPreferences(List.of(TravelerPreferences.Category.ACTIVE_RECREATION,TravelerPreferences.Category.NATURE),
                List.of(TravelerPreferences.Category.SHOPPING),Pace.SLOW,TravelerPreferences.TransportPreference.WALK,
                4,45,LocalTime.of(10,0),LocalTime.of(18,30),List.of(TravelerPreferences.FoodPreference.LOCAL_CUISINE),
                TravelerPreferences.SpendingLevel.ECONOMY,false).validated();
    }
    private static TravelerPreferences raw(List<TravelerPreferences.Category> a,List<TravelerPreferences.Category> b,
            Pace pace,Integer km,Integer minutes,LocalTime start,LocalTime end) {
        return new TravelerPreferences(a,b,pace,null,km,minutes,start,end,null,null,null);
    }
    private static RouteGenerationRequest route(List<String> interests) {
        return new RouteGenerationRequest(10L,"Казань",BigDecimal.valueOf(55.79),BigDecimal.valueOf(49.1),
                "Europe/Moscow",LocalDate.of(2027,5,10),LocalDate.of(2027,5,11),BigDecimal.valueOf(10000),2,2,0,
                "RUB",interests,new RoutePreferences(Pace.MODERATE,false,10),false,null);
    }

    @Test
    void structuredPreferencesNormalizeAndRoundTripWithoutPersonalIdentifiers() {
        var p=preferences();
        String encoded=JSON.writeValueAsString(p);
        assertEquals(p,JSON.readValue(encoded,TravelerPreferences.class).validated());
        assertTrue(encoded.contains("ACTIVE_RECREATION"));assertTrue(encoded.contains("preferFreeEvents"));
        assertFalse(encoded.contains("userId"));assertFalse(encoded.contains("consentedAt"));assertFalse(encoded.contains("revision"));
        assertEquals(List.of("активный отдых","природа"),p.favoriteLabels());
        assertTrue(raw(null,null,null,null,null,null,null).validated().favoriteCategories().isEmpty());
    }

    @Test
    void badOrConflictingCategoryListsRejected() {
        var museum=TravelerPreferences.Category.MUSEUMS;
        assertThrows(BadRequestException.class,()->raw(List.of(museum,museum),null,null,null,null,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(List.of(museum),List.of(museum),null,null,null,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(Arrays.asList(museum,null),null,null,null,null,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(Arrays.asList(TravelerPreferences.Category.values()),null,null,null,null,null,null).validated());
    }

    @Test
    void limitsAndOrderedMinutePrecisionTimesAreValidated() {
        assertThrows(BadRequestException.class,()->raw(null,null,Pace.INDIVIDUAL,null,null,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(null,null,null,0,null,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(null,null,null,51,null,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(null,null,null,10,241,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(null,null,null,10,4,null,null).validated());
        assertThrows(BadRequestException.class,()->raw(null,null,null,10,45,LocalTime.of(18,0),LocalTime.of(10,0)).validated());
        assertThrows(BadRequestException.class,()->raw(null,null,null,10,45,LocalTime.of(10,0,1),null).validated());
    }

    @Test
    void selectionPromptContainsOnlyRelevantHintsAndTripInterestsWin() {
        var p=preferences();var builder=new RoutePromptBuilder();
        var request=route(List.of("музеи"));
        var prompt=JSON.readTree(builder.userPrompt(request,List.of(),p.routeHints(request.interests())));
        var hints=prompt.get("travelerPreferences");
        assertTrue(hints.get("dislikedCategories").toString().contains("SHOPPING"));
        assertFalse(hints.has("favoriteCategories"));
        assertFalse(hints.has("foodPreferences"));assertFalse(hints.has("maxContinuousWalkingMinutes"));
        assertFalse(hints.has("preferredDayStart"));assertFalse(hints.has("spendingLevel"));assertFalse(hints.has("pace"));
        assertTrue(prompt.get("interests").toString().contains("музеи"));
        assertTrue(builder.userPrompt(route(List.of()),List.of(),p.routeHints(List.of())).contains("ACTIVE_RECREATION"));
        assertFalse(builder.userPrompt(request,List.of()).contains("travelerPreferences"));
    }

    @Test
    void chatContextWithoutExplicitProfileIsUnchangedAndProfileHasNoAccountFields() {
        var request=new ChatRequest(10L,"Казань",BigDecimal.TEN,1,List.of(),null,null,null,"Подскажи прогулку",List.of(),List.of(),
                new ChatRequest.TripSettings(Pace.INTENSE,"TAXI",10,null,null));
        var builder=new ChatPromptBuilder();
        assertFalse(builder.userPrompt(request).contains("ACTIVE_RECREATION"));
        String text=builder.userPrompt(request,preferences());
        assertTrue(text.contains("ACTIVE_RECREATION"));assertTrue(text.contains("LOCAL_CUISINE"));
        assertTrue(text.contains("maxContinuousWalkingMinutes"));assertTrue(text.contains("INTENSE"));assertTrue(text.contains("TAXI"));assertFalse(text.contains("userId"));assertFalse(text.contains("allowAi"));
    }

    @Test
    void jobPayloadRecordsIntentOnlyAndOldRequestsStayCompatible() {
        var request=route(List.of()).withTravelerProfileUsage(true);
        var encoded=JSON.writeValueAsString(request.withWeather(null).withPartial(new RouteGenerationRequest.PartialScope(List.of(1L))));
        assertTrue(encoded.contains("\"useTravelerProfile\":true"));
        assertFalse(encoded.contains("favoriteCategories"));assertFalse(encoded.contains("foodPreferences"));
        assertEquals(Boolean.TRUE,JSON.readValue(encoded,RouteGenerationRequest.class).useTravelerProfile());
        assertFalse(JSON.writeValueAsString(route(List.of())).contains("useTravelerProfile"));
        assertNull(JSON.readValue(JSON.writeValueAsString(route(List.of())),RouteGenerationRequest.class).useTravelerProfile());
        assertFalse(JSON.writeValueAsString(new GenerateItineraryRequest(false,null,null)).contains("useTravelerProfile"));
        assertFalse(JSON.writeValueAsString(new PartialRebuildRequest(1L,List.of(1L))).contains("useTravelerProfile"));
        assertFalse(JSON.writeValueAsString(new SendChatMessageRequest("Привет",null)).contains("useTravelerProfile"));
    }
}
