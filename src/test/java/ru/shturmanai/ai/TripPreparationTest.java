package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.exception.BadRequestException;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static ru.shturmanai.ai.TripPreparation.*;

class TripPreparationTest {
    private static final JsonMapper JSON=JsonMapper.builder().findAndAddModules().build();
    private static final LocalDate DATE=LocalDate.of(2027,5,10);
    private static Fields fields(LocalDate start,LocalDate end,int adults,int children) {
        return new Fields(" Казань ",start,end,new BigDecimal("25000"),adults,children,List.of("музеи"),
                Pace.SLOW,"WALK",5);
    }
    private static SearchHint name(String name) {return new SearchHint(Kind.NAME,name,Category.museum,List.of());}
    private static SearchHint category(Category c) {return new SearchHint(Kind.CATEGORY,"произвольная рубрика",c,List.of());}
    private static String output(String fields,String queries,boolean unresolved) {
        return "{\"fields\":"+fields+",\"queries\":"+queries+",\"needsClarification\":"+unresolved+"}";
    }
    @Test void asksForMissingInputsAndNeverGuessesCounts() {
        var f=Fields.empty();
        assertEquals(6,f.questions().size());
        var partial=f.merge(new Fields("Казань",null,null,null,2,null,null,null,null,null));
        assertTrue(partial.questions().contains("CHILDREN_REQUIRED"));
        assertThrows(BadRequestException.class,partial::createRequest);
    }
    @Test void explicitlyConfirmedStructuredInputMapsToCreateRequest() {
        var f=fields(DATE,DATE,2,1);
        assertTrue(f.questions().isEmpty());
        var request=f.createRequest();
        assertEquals("Казань",request.city());
        assertEquals("RUB",request.currency());
        assertEquals(3,request.peopleCount());
        assertEquals(1,request.childrenCount());
        assertEquals(new BigDecimal("25000.00"),request.budget());
        assertEquals(false,request.applyTravelerProfileDefaults());
    }
    @Test void detectsDateAndGroupConflicts() {
        assertTrue(fields(DATE,DATE.plusDays(14),2,0).questions().contains("DATE_RANGE_INVALID"));
        assertTrue(fields(DATE,DATE.minusDays(1),2,0).questions().contains("DATE_RANGE_INVALID"));
        assertTrue(fields(DATE,DATE,20,1).questions().contains("GROUP_SIZE_INVALID"));
        assertTrue(fields(DATE,DATE.plusDays(13),20,0).questions().isEmpty());
    }
    @Test void boundedTextAndPrivateDataValidation() {
        assertThrows(BadRequestException.class,()->validateMessage("a".repeat(2001)));
        assertThrows(BadRequestException.class,()->validateMessage("пишите на user@example.ru"));
        assertThrows(BadRequestException.class,()->validateMessage("мой пароль: secret"));
        assertThrows(BadRequestException.class,()->validateMessage("https://example.test"));
        assertEquals("Хочу в Казань 2027-05-10",validateMessage(" Хочу в Казань 2027-05-10 "));
    }
    @Test void parsesOnlyTypedFieldsAndExplicitNames() {
        String q="""
                [{"kind":"NAME","text":"Казанский Кремль","category":"architecture","interests":[]},
                 {"kind":"NAME","text":"Несуществующий музей","category":"museum","interests":[]},
                 {"kind":"CATEGORY","text":"какие-то объекты","category":"museum","interests":["история"]},
                 {"kind":"CATEGORY","text":"ещё объекты","category":"untrusted","interests":[]}]
                """;
        var parsed=TripPreparationPrompt.parse(JSON,output("""
                {"city":"Казань","startDate":"2027-05-10","budget":25000.50,"adultsCount":2}
                """,q,true),"Казанский Кремль, интересует история");
        assertEquals(DATE,parsed.fields().startDate());
        assertEquals(new BigDecimal("25000.50"),parsed.fields().budget());
        assertNull(parsed.fields().childrenCount());
        assertEquals(List.of("Казанский Кремль","музеи"),parsed.queries().stream().map(SearchHint::text).toList());
        assertTrue(parsed.needsClarification());
    }
    @Test void rejectsExtraKeysDuplicateKeysAndTrailingContent() {
        for(String bad:List.of(output("{\"city\":\"Казань\",\"id\":1}","[]",false),
                output("{\"city\":\"Казань\",\"city\":\"Москва\"}","[]",false),
                output("{}","[]",false)+" {}",
                "{\"fields\":{},\"queries\":[],\"needsClarification\":false,\"route\":[]}"))
            assertThrows(AiResponseException.class,()->TripPreparationPrompt.parse(JSON,bad,"Казань"));
    }
    @Test void rejectsWrongTypesInvalidDatesAndMalformedQuery() {
        for(String bad:List.of(output("{\"adultsCount\":\"2\"}","[]",false),
                output("{\"budget\":-1}","[]",false),
                output("{\"startDate\":\"2027-02-31\"}","[]",false),
                output("{\"pace\":\"UNKNOWN\"}","[]",false),
                output("{}","[{\"kind\":\"NAME\",\"text\":\"Музей\",\"category\":\"museum\",\"interests\":[],\"id\":\"1\"}]",false)))
            assertThrows(AiResponseException.class,()->TripPreparationPrompt.parse(JSON,bad,"Музей"));
    }
    @Test void unresolvedConditionBlocksConfirmationEvenWhenComplete() {
        var d=new Data(fields(DATE,DATE,1,0),List.of(),true);
        assertEquals(List.of("REVIEW_UNRESOLVED_REQUIREMENTS"),d.questions());
    }
    @Test void searchIsBoundedDeduplicatedAndPreservesOrdinarySearch() {
        var base=List.of("история","парки","музеи","архитектура","природа","театр");
        assertEquals(base,searchPhrases(base,List.of(),false));
        assertEquals(List.of("история","кафе","парки","музеи","архитектура","природа"),searchPhrases(base,List.of(),true));
        var searched=searchPhrases(base,List.of(name("Кремль"),name("КРЕМЛЬ"),category(Category.park)),true);
        assertEquals(6,searched.size());
        assertTrue(searched.contains("Кремль"));
        assertTrue(searched.contains("кафе"));
        assertEquals(1L,searched.stream().filter(s->s.equalsIgnoreCase("Кремль")).count());
    }
    @Test void oldJobPayloadAndAllCopiesRemainCompatible() {
        var request=new RouteGenerationRequest(1L,"Казань",BigDecimal.ONE,BigDecimal.ONE,"Europe/Moscow",
                DATE,DATE,BigDecimal.TEN,1,1,0,"RUB",List.of(),null,false,null);
        var old=JSON.valueToTree(request);
        ((tools.jackson.databind.node.ObjectNode)old).remove("searchHints");
        var restored=JSON.treeToValue(old,RouteGenerationRequest.class);
        assertTrue(restored.searchHints().isEmpty());
        var hints=List.of(name("Кремль"));
        var changed=restored.withSearchHints(hints).withPlannerProfile(PlannerProfile.DEFAULT)
                .withWeather(null).withGroupInterests(GroupTravelInterests.EMPTY).withTravelerProfileUsage(true)
                .withPartial(new RouteGenerationRequest.PartialScope(List.of(1L)));
        assertEquals(hints,changed.searchHints());
        assertEquals(hints,JSON.readValue(JSON.writeValueAsString(changed),RouteGenerationRequest.class).searchHints());
    }
}
