package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.integration.catalog.CatalogPlace;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CatalogGenerationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ServerRulesRouteBuilder builder = new ServerRulesRouteBuilder();
    private final AiRouteValidator validator = new AiRouteValidator(JSON, 25);

    static CatalogPlace place(String id, String name, String latitude) {
        return new CatalogPlace(id, name, "Тестовый адрес", new BigDecimal(latitude),
                new BigDecimal("49.100000"), new BigDecimal("4.5"), 20,
                List.of("Музеи"), List.of("https://example.invalid/photo"), "branch");
    }

    static RouteGenerationRequest request(String transport, int walkingKm) {
        return new RouteGenerationRequest(10L, "Казань", new BigDecimal("55.790000"), new BigDecimal("49.100000"),
                "Europe/Moscow", LocalDate.of(2027, 5, 10), LocalDate.of(2027, 5, 11),
                new BigDecimal("10000"), 2, 2, 0, "RUB", List.of("музеи"),
                new RoutePreferences(Pace.SLOW, false, walkingKm, transport, PacePolicy.SLOW), false, null);
    }

    @Test
    void selectionReturnsOnlyCanonicalCatalogObjects() {
        var a = place("a", "Музей А", "55.790000");
        var b = place("b", "Музей Б", "55.791000");
        var selected = CatalogCandidates.select("{\"placeIds\":[\"b\"]}", List.of(a, b), JSON);
        assertEquals(1, selected.size());
        assertEquals(b.externalId(), selected.getFirst().externalId());
        assertEquals(b.name(), selected.getFirst().name());
        assertEquals(b.latitude(), selected.getFirst().latitude());
        assertTrue(selected.getFirst().photos().isEmpty());
    }

    @Test
    void fakeDuplicateMalformedOrExtraDataRejectsEntireSelection() {
        var known = List.of(place("a", "Музей", "55.790000"), place("b", "Галерея", "55.791000"));
        for (String invalid : List.of(
                "{\"placeIds\":[\"a\",\"invented\"]}", "{\"placeIds\":[\"a\",\"a\"]}",
                "{\"placeIds\":[1]}", "{\"placeIds\":[]}", "{\"placeIds\":[\"a\"],\"name\":\"fake\"}",
                "{\"placeIds\":[\"a\"]}{\"placeIds\":[\"b\"]}",
                "{\"placeIds\":[\"a\"],\"placeIds\":[\"b\"]}", "not json")) {
            assertThrows(AiResponseException.class, () -> CatalogCandidates.select(invalid, known, JSON), invalid);
        }
    }

    @Test
    void catalogRequiresIdentityCoordinatesAndKnownObjectType() {
        var valid = place("a", "Музей", "55.790000");
        var region = new CatalogPlace("region", "Город", null, valid.latitude(), valid.longitude(),
                null, null, List.of(), List.of(), "adm_div");
        var invalid = place("", "Без ID", "55.790000");
        var outside = place("bad", "Некорректные координаты", "100");
        assertEquals(List.of("a"), List.copyOf(CatalogCandidates.index(
                List.of(valid, valid, region, invalid, outside)).keySet()));
    }

    @Test
    void promptContainsCatalogIdsNotPhotosOrAddresses() {
        var prompt = new RoutePromptBuilder().userPrompt(request(null, 10),
                List.of(place("a", "Тестовый \"музей\"\n", "55.790000")));
        var node = JSON.readTree(prompt).path("candidates").get(0);
        assertEquals("a", node.path("id").asString());
        assertFalse(node.has("photos"));
        assertFalse(node.has("address"));
        assertFalse(node.has("price"));
    }

    @Test
    void partialPlanKeepsFreeDaysAndNeverRepeatsIdsOrInventsPrices() {
        var request = request(null, 10);
        var a = place("a", "Музей \"А\"\nЭкспозиция", "55.790000");
        var candidates = List.of(a, a);
        var raw = builder.build(request, candidates, SelectionMode.AI);
        var route = validator.validateCatalog(raw, request, CatalogCandidates.index(candidates));
        assertEquals(2, route.days().size());
        assertEquals(1, route.days().getFirst().points().size());
        assertTrue(route.days().getLast().points().isEmpty());
        assertEquals("a", route.days().getFirst().points().getFirst().dgisId());
        assertEquals(a.name(), route.days().getFirst().points().getFirst().name());
        assertNull(route.days().getFirst().points().getFirst().cost());
        assertFalse(route.problems().isEmpty());
        assertFalse(raw.contains("AI_FALLBACK"));
    }

    @Test
    void strictRouteRejectsChangedIdentityCoordinatesAndPrices() {
        var request = request(null, 10);
        var candidates = List.of(place("a", "Музей", "55.790000"));
        var raw = builder.build(request, candidates);
        var index = CatalogCandidates.index(candidates);
        assertThrows(AiResponseException.class, () -> validator.validateCatalog(
                raw.replace("\"dgisId\":\"a\"", "\"dgisId\":\"invented\""), request, index));
        assertThrows(AiResponseException.class, () -> validator.validateCatalog(
                raw.replace("\"name\":\"Музей\"", "\"name\":\"Чужое место\""), request, index));
        assertThrows(AiResponseException.class, () -> validator.validateCatalog(
                raw.replace("55.790000", "55.800000"), request, index));
        assertThrows(AiResponseException.class, () -> validator.validateCatalog(
                raw.replace("\"dgisId\":\"a\"", "\"costEstimate\":100,\"dgisId\":\"a\""), request, index));
    }

    @Test
    void unreachablePlacesAreNotForcedIntoSchedule() {
        var request = request("WALK", 1);
        var candidates = List.of(place("a", "Музей", "55.900000"));
        var raw = builder.build(request, candidates, SelectionMode.AI);
        assertTrue(JSON.readTree(raw).path("days").get(0).path("points").isEmpty());
        assertThrows(AiResponseException.class, () -> validator.validateCatalog(
                raw, request, CatalogCandidates.index(candidates)));
    }

    @Test
    void validDailyScheduleKeepsTimesUnderPacePolicyNotLegacyMinGap() {
        var request = request("WALK", 10);
        List<CatalogPlace> candidates = new ArrayList<>();
        for (int i = 0; i < 10; i++) candidates.add(place("id" + i, "Музей " + i, "55.790000"));
        var raw = builder.build(request, candidates);
        var route = validator.validateCatalog(raw, request, CatalogCandidates.index(candidates));
        assertTrue(route.problems().isEmpty());
        assertEquals(10, route.days().stream().mapToInt(d -> d.points().size()).sum());
        for (var day : route.days()) for (var p : day.points()) {
            assertNotNull(p.start());
            assertNotNull(p.end());
        }
    }
}
