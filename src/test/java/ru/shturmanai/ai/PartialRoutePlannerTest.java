package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.*;
import ru.shturmanai.integration.catalog.CatalogOpeningHours;
import ru.shturmanai.integration.catalog.CatalogPlace;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class PartialRoutePlannerTest {
    private final RouteGenerationRequest request = CatalogGenerationTest.request("WALK", 10);
    private final PartialRoutePlanner planner = new PartialRoutePlanner();
    private final LocalDate day = request.startDate();
    private final LocalDateTime before = day.minusDays(1).atStartOfDay();

    private RoutePoint point(String id, int index, int hour) {
        RoutePoint p = new RoutePoint();
        p.setId((long) index);
        p.setDgisId(id);
        p.setCatalogVerifiedAt(before);
        p.setSource(PointSource.AI);
        p.setLatitude(request.latitude());
        p.setLongitude(request.longitude());
        p.setStartTime(LocalTime.of(hour, 0));
        p.setEndTime(LocalTime.of(hour, 0).plusMinutes(90));
        p.setOrderIndex(index);
        if (index > 1) {
            p.setTransportMode(TransportMode.WALK);
            p.setTransportMinutes(1);
        }
        return p;
    }

    private CatalogPlace fresh(String id) { return CatalogGenerationTest.place(id, "Музей", "55.790000"); }

    @Test
    void replacementKeepsProtectedIntervalAndOnlyChangesIncomingAutomaticTransport() {
        var a = point("a", 1, 10);
        var b = point("b", 2, 12);
        b.setRequiredPlace(true);
        var visits = planner.planDay(request, day, List.of(a,b), List.of(fresh("new")), new HashSet<>(), before);
        assertEquals("new", visits.getFirst().replacement().externalId());
        assertEquals(a.getStartTime(), visits.getFirst().start());
        assertNull(visits.getLast().replacement());
        assertTrue(visits.getLast().transportChanged());
        assertEquals(b.getStartTime(), visits.getLast().start());
        assertEquals("a", a.getDgisId()); // планировщик не изменяет сущности
    }

    @Test
    void manualIncomingAndVisitedOriginCannotBeChanged() {
        var a = point("a", 1, 10);
        var b = point("b", 2, 12);
        var c = point("c", 3, 14);
        b.setManualTransport(true);
        c.setVisited(true);
        assertFalse(PartialRoutePlanner.canAttempt(List.of(a,b,c), day, before));
        assertTrue(planner.planDay(request, day, List.of(a,b,c), List.of(fresh("new")), new HashSet<>(), before)
                .stream().noneMatch(v -> v.replacement() != null || v.transportChanged()));
    }

    @Test
    void closedDistantAndAlreadyUsedCandidatesDoNotReplaceEvenIfRated() {
        var p = fresh("closed");
        var closed = new CatalogPlace(p.externalId(), p.name(), p.address(), p.latitude(), p.longitude(),
                p.rating(), p.reviewsCount(), p.rubrics(), p.photos(), p.type(),
                new CatalogOpeningHours(Map.of(), Map.of(day,List.of()), null, null));
        var distant = CatalogGenerationTest.place("far", "Музей", "56.790000");
        var a = point("a", 1, 10);
        var visits = planner.planDay(request, day, List.of(a), List.of(closed,distant,fresh("used")),
                new HashSet<>(List.of("used")), before);
        assertNull(visits.getFirst().replacement());
    }

    @Test
    void untimedManualPointAndElapsedSlotAreNotRebuilt() {
        var a = point("a", 1, 10);
        var b = point("b", 2, 12);
        b.setSource(PointSource.USER);
        b.setStartTime(null);
        assertFalse(PartialRoutePlanner.canAttempt(List.of(a,b), day, before));
        assertFalse(PartialRoutePlanner.canAttempt(List.of(a), day, day.atTime(10, 0)));
        assertFalse(PartialRoutePlanner.canAttempt(List.of(a), day, day.plusDays(1).atStartOfDay()));
    }

    @Test
    void candidateIsUsedOnlyOnceAcrossSlotsAndDays() {
        var a = point("a", 1, 10);
        var b = point("b", 2, 12);
        var used = new HashSet<String>();
        var candidates = List.of(fresh("new"));
        var visits = planner.planDay(request, day, List.of(a,b), candidates, used, before);
        assertEquals(1, visits.stream().filter(v -> v.replacement() != null).count());
        assertTrue(used.contains("new"));
        assertTrue(planner.planDay(request, day.plusDays(1), List.of(a,b), candidates, used, before)
                .stream().noneMatch(v -> v.replacement() != null));
    }
}
