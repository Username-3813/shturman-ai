package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.exception.BadRequestException;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static ru.shturmanai.ai.TravelerPreferences.Category.*;
import static org.junit.jupiter.api.Assertions.*;

class GroupTravelInterestsTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();

    private static GroupTravelInterests.Selection vote(List<TravelerPreferences.Category> liked,
            List<TravelerPreferences.Category> disliked) {
        return new GroupTravelInterests.Selection(liked,disliked).validated();
    }
    private static GroupTravelInterests group() {
        return GroupTravelInterests.aggregate(List.of(
                vote(List.of(PARKS,NATURE,FOOD),List.of(SHOPPING)),
                vote(List.of(MUSEUMS,ART),List.of(PARKS))));
    }

    @Test
    void selectionValidationRejectsEmptyDuplicateOverlapNullAndOversizedLists() {
        assertThrows(BadRequestException.class,()->vote(null,null));
        assertThrows(BadRequestException.class,()->vote(List.of(PARKS,PARKS),null));
        assertThrows(BadRequestException.class,()->vote(List.of(PARKS),List.of(PARKS)));
        assertThrows(BadRequestException.class,()->vote(Arrays.asList(PARKS,null),null));
        assertThrows(BadRequestException.class,()->vote(Arrays.asList(TravelerPreferences.Category.values()),null));
        assertEquals(List.of(),vote(null,List.of(PARKS)).liked());
    }

    @Test
    void aggregationCountsEachMemberOnceAndPreservesConflictingVotes() {
        var g=group();
        assertEquals(2,g.hints().contributors());
        assertTrue(g.hints().categories().contains(new GroupTravelInterests.Tally(PARKS,1,1)));
        assertTrue(g.hints().categories().contains(new GroupTravelInterests.Tally(SHOPPING,0,1)));
        assertEquals(List.of(PARKS,MUSEUMS,NATURE,ART,FOOD),g.searchOrder());
        assertTrue(GroupTravelInterests.aggregate(List.of()).isEmpty());
    }

    @Test
    void ownerAndParticipantsShareExistingSearchLimit() {
        var queries=group().queryPhrases(List.of(" Архитектура ","история","ТЕАТРЫ","наука","ещё","последнее"));
        assertEquals(List.of("архитектура",PARKS.label(),"история",MUSEUMS.label(),"театры",NATURE.label()),queries);
        assertEquals(List.of("достопримечательности","музеи","парки"),GroupTravelInterests.EMPTY.queryPhrases(List.of()));
        var dedup=group().queryPhrases(List.of(" ПАРКИ ","парки"));
        assertEquals(1L,dedup.stream().filter(PARKS.label()::equals).count());
        assertTrue(dedup.size()<=6);
    }

    @Test
    void conflictingVotesAreNeutralAndDislikedCategoriesAreSoftPenalties() {
        var g=group();
        assertEquals(0.5,g.score("Парк",List.of()));
        assertEquals(0.75,g.score("Музей",List.of()));
        assertEquals(0.25,g.score("Торговый центр",List.of()));
        assertEquals(0.5,g.score("Объект",List.of()));
        assertEquals(0.5,GroupTravelInterests.EMPTY.score("Музей",List.of()));
    }

    @Test
    void groupContextIsNotPersistedInJobAndCannotBeInjectedThroughPayload() {
        var r=new RouteGenerationRequest(10L,"Казань",BigDecimal.valueOf(55.79),BigDecimal.valueOf(49.1),
                "Europe/Moscow",LocalDate.of(2027,5,10),LocalDate.of(2027,5,11),BigDecimal.TEN,2,2,0,
                "RUB",List.of("архитектура"),new RoutePreferences(Pace.MODERATE,false,10),false,null)
                .withGroupInterests(group()).withWeather(null).withTravelerProfileUsage(true)
                .withPartial(new RouteGenerationRequest.PartialScope(List.of(1L)));
        assertEquals(group(),r.groupInterests());
        String payload=JSON.writeValueAsString(r);
        assertFalse(payload.contains("groupInterests"));
        assertFalse(payload.contains("SHOPPING"));
        assertTrue(JSON.readValue(payload,RouteGenerationRequest.class).groupInterests().isEmpty());
        String forged=payload.substring(0,payload.length()-1)+",\"groupInterests\":"+JSON.writeValueAsString(group())+"}";
        assertTrue(JSON.readValue(forged,RouteGenerationRequest.class).groupInterests().isEmpty());
        var prompt=JSON.readTree(new RoutePromptBuilder().userPrompt(r,List.of()));
        assertEquals(2,prompt.path("groupInterests").path("contributors").asInt());
        assertTrue(prompt.path("groupInterests").toString().contains("SHOPPING"));
        assertFalse(prompt.path("groupInterests").toString().contains("memberId"));
        assertFalse(prompt.path("groupInterests").toString().contains("searchOrder"));
    }

    @Test
    void chatReceivesAggregateNotParticipantIdentities() {
        var r=new ChatRequest(10L,"Казань",BigDecimal.TEN,2,List.of(),null,null,null,
                "Подскажи маршрут",List.of(),List.of(),null,group().hints());
        String prompt=new ChatPromptBuilder().userPrompt(r);
        assertTrue(prompt.contains("\"contributors\":2"));
        assertTrue(prompt.contains("SHOPPING"));
        assertFalse(prompt.contains("memberId"));
        assertFalse(prompt.contains("searchOrder"));
        assertFalse(prompt.contains("travelerPreferences"));
    }
}
