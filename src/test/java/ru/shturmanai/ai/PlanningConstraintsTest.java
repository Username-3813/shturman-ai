package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.integration.catalog.CatalogPlace;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlanningConstraintsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ServerRulesRouteBuilder builder = new ServerRulesRouteBuilder();
    private final AiRouteValidator validator = new AiRouteValidator(JSON, 25);
    private static final LocalDate MONDAY = LocalDate.of(2027, 5, 10);

    private CatalogOpeningHours hours(String week, String special) {
        return CatalogOpeningHours.parse(JSON.readTree(week), JSON.readTree(special));
    }

    private CatalogPlace place(String id, CatalogOpeningHours hours) {
        var p = CatalogGenerationTest.place(id, "Музей " + id, "55.790000");
        return new CatalogPlace(p.externalId(), p.name(), p.address(), p.latitude(), p.longitude(),
                p.rating(), p.reviewsCount(), p.rubrics(), p.photos(), p.type(), hours);
    }

    private RouteGenerationRequest request(LocalDate end, LocalTime arrival, LocalTime departure, List<String> required) {
        var r = CatalogGenerationTest.request("WALK", 10);
        return new RouteGenerationRequest(r.tripId(), r.city(), r.latitude(), r.longitude(), r.timezone(),
                MONDAY, end, r.budget(), r.peopleCount(), r.adultsCount(), r.childrenCount(), r.currency(),
                r.interests(), r.preferences(), r.regenerate(), null,
                new PlanningConstraints(arrival, departure, required, false));
    }

    @Test
    void lunchBreakIsNotUsableTime() {
        var opening = hours("""
                {"Mon":{"working_hours":[{"from":"09:00","to":"12:00"},{"from":"13:00","to":"18:00"}]}}
                """, "[]");
        assertEquals(780, CatalogOpeningHours.earliest(opening, MONDAY, 690, 90, 1080));
        assertEquals(-1, CatalogOpeningHours.earliest(opening, MONDAY, 1020, 90, 1080));
        assertEquals(-1, CatalogOpeningHours.earliest(opening, MONDAY.plusDays(1), 540, 30, 1200));
    }

    @Test
    void holidaysOverrideWeekAndExplicitClosedDay() {
        var opening = hours("""
                {"Mon":{"working_hours":[{"from":"09:00","to":"18:00"}]},
                 "Tue":{"working_hours":[{"from":"09:00","to":"18:00"}]}}
                """, """
                [{"date":"2027-05-10","working_hours":[]},
                 {"date":"2027-05-11","working_hours":[{"from":"14:00","to":"17:00"}]}]
                """);
        assertEquals(-1, CatalogOpeningHours.earliest(opening, MONDAY, 540, 30, 1200));
        assertEquals(840, CatalogOpeningHours.earliest(opening, MONDAY.plusDays(1), 540, 30, 1200));
    }

    @Test
    void overnightAndRoundTheClockAreHandled() {
        var opening = hours("""
                {"Mon":{"working_hours":[{"from":"22:00","to":"03:00"}]}}
                """, "[]");
        assertEquals(60, CatalogOpeningHours.earliest(opening, MONDAY.plusDays(1), 60, 90, 180));
        assertEquals(-1, CatalogOpeningHours.earliest(opening, MONDAY.plusDays(1), 100, 90, 240));
        var all = hours("{\"is_24x7\":true}", "[]");
        assertEquals(540, CatalogOpeningHours.earliest(all, MONDAY, 540, 90, 1200));
    }

    @Test
    void absentInvalidAndExpiredHoursRemainUnknown() {
        assertNull(hours("{}", "[]"));
        assertNull(hours("{\"Mon\":{\"working_hours\":[{\"from\":\"n/a\",\"to\":\"18:00\"}]}}", "[]"));
        var expired = hours("{\"is_24x7\":true,\"date_to\":\"2027-05-09\"}", "[]");
        assertFalse(CatalogOpeningHours.known(expired, MONDAY));
        assertEquals(540, CatalogOpeningHours.earliest(expired, MONDAY, 540, 90, 1200));
    }

    @Test
    void arrivalDepartureAndOpeningLimitTheWholeVisitAndValidatorRejectsTampering() {
        var r = request(MONDAY, LocalTime.of(12, 0), LocalTime.of(16, 0), List.of("a"));
        var p = place("a", hours("""
                {"Mon":{"working_hours":[{"from":"13:00","to":"15:00"}]}}
                """, "[]"));
        var raw = builder.build(r, List.of(p), SelectionMode.AI);
        var validated = validator.validateCatalog(raw, r, CatalogCandidates.index(List.of(p)));
        var point = validated.days().getFirst().points().getFirst();
        assertEquals(LocalTime.of(13, 0), point.start());
        assertEquals(LocalTime.of(14, 30), point.end());
        assertThrows(AiResponseException.class, () -> validator.validateCatalog(
                raw.replace("13:00", "12:30"), r, CatalogCandidates.index(List.of(p))));
    }

    @Test
    void firstAndLastDayHaveIndependentWindows() {
        var r = request(MONDAY.plusDays(1), LocalTime.of(20, 0), LocalTime.of(12, 0), List.of("a"));
        var p = place("a", hours("{\"is_24x7\":true}", "[]"));
        var plan = validator.validateCatalog(builder.build(r, List.of(p)), r, CatalogCandidates.index(List.of(p)));
        assertTrue(plan.days().getFirst().points().isEmpty());
        assertEquals("a", plan.days().getLast().points().getFirst().dgisId());
        assertFalse(plan.days().getLast().points().getFirst().end().isAfter(LocalTime.of(12, 0)));
    }

    @Test
    void requiredPlaceThatCannotFitFailsInsteadOfDisappearing() {
        var r = request(MONDAY, LocalTime.of(12, 0), LocalTime.of(13, 0), List.of("a"));
        var places = List.of(place("a", null), place("b", null));
        assertThrows(AiResponseException.class, () -> builder.build(r, places));
        assertThrows(AiResponseException.class, () -> builder.build(r, List.of(places.getLast())));
    }

    @Test
    void optionalPlaceWithUnknownHoursIsExplicitlyFlagged() {
        var r = request(MONDAY, null, null, List.of());
        var p = place("unknown", null);
        var raw = builder.build(r, List.of(p), SelectionMode.AI);
        assertTrue(raw.contains("OPENING_HOURS_UNKNOWN"));
        assertNotNull(validator.validateCatalog(raw, r, CatalogCandidates.index(List.of(p))));
    }

    @Test
    void planningOmittedDoesNotChangeV22RequestJson() {
        var request = new ru.shturmanai.dto.request.GenerateItineraryRequest(false, null, null);
        assertFalse(JSON.valueToTree(request).has("planning"));
        var old = JSON.readValue("{\"regenerate\":false,\"expectedRouteVersion\":null,\"preferences\":null}",
                ru.shturmanai.dto.request.GenerateItineraryRequest.class);
        assertEquals(request, old);
    }
}
