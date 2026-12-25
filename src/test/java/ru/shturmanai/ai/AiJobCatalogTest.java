package ru.shturmanai.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.ProviderBudgetException;
import ru.shturmanai.integration.catalog.DgisCatalogClient;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.service.AiJobService;
import ru.shturmanai.service.ItineraryApplyService;
import ru.shturmanai.service.SwitchService;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AiJobCatalogTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final AiJobService jobs = mock(AiJobService.class);
    private final ItineraryApplyService apply = mock(ItineraryApplyService.class);
    private final AiClient ai = mock(AiClient.class);
    private final WeatherClient weather = mock(WeatherClient.class);
    private final DgisCatalogClient catalog = mock(DgisCatalogClient.class);
    private final SwitchService switches = mock(SwitchService.class);
    private final RouteGenerationRequest request = CatalogGenerationTest.request(null, 10);
    private final ru.shturmanai.service.TravelerProfileService profiles=mock(ru.shturmanai.service.TravelerProfileService.class);
    private final ru.shturmanai.service.GroupInterestService groupInterests=mock(ru.shturmanai.service.GroupInterestService.class);
    private final AiJobRunner runner = new AiJobRunner(jobs, apply, ai, weather, catalog,
            new ServerRulesRouteBuilder(), switches, true, json, 25,profiles,groupInterests);

    @BeforeEach
    void claim() {
        when(switches.isEnabled(ServiceSwitch.Service.GENERATION)).thenReturn(true);
        when(groupInterests.forPlanning(9L,request.tripId())).thenReturn(GroupTravelInterests.EMPTY);
        when(jobs.claimNext()).thenReturn(Optional.of(new AiJobService.ClaimedJob(1L,
                json.writeValueAsString(request), 9L)));
    }

    @Test
    void catalogIsReadBeforeAiAndSelectionUsesOnlyReturnedIds() {
        var a = CatalogGenerationTest.place("a", "Музей А", "55.790000");
        var b = CatalogGenerationTest.place("b", "Музей Б", "55.791000");
        when(catalog.search(anyString(), any(), any())).thenReturn(List.of(a, b, a,
                CatalogGenerationTest.place("far", "Далеко", "57.790000")));
        when(ai.generateRoute(any(), anyList())).thenReturn(new RouteGenerationResult("{\"placeIds\":[\"b\"]}"));
        runner.runNext();
        var ordered = inOrder(catalog, ai, apply);
        ordered.verify(catalog).search(eq("музеи"), any(), any());
        ordered.verify(ai).generateRoute(any(), argThat(places -> places.size() == 2));
        ordered.verify(apply).prepare(eq(1L), contains("\"dgisId\":\"b\""), any(),
                argThat(places -> places.size() == 1 && places.getFirst().externalId().equals("b")));
        ordered.verify(apply).apply(eq(1L), contains("\"dgisId\":\"b\""), eq(SelectionMode.AI), isNull(), isNull());
    }

    @Test
    void groupSearchAndSelectionUseCurrentAggregatedInterests() {
        var group=GroupTravelInterests.aggregate(List.of(new GroupTravelInterests.Selection(
                List.of(TravelerPreferences.Category.PARKS),List.of()).validated()));
        when(groupInterests.forPlanning(9L,request.tripId())).thenReturn(group);
        var a=CatalogGenerationTest.place("a","Музей","55.790000");
        var b=CatalogGenerationTest.place("b","Парк","55.791000");
        when(catalog.search(eq("музеи"),any(),any())).thenReturn(List.of(a));
        when(catalog.search(eq("парки"),any(),any())).thenReturn(List.of(b));
        when(ai.generateRoute(any(),anyList())).thenReturn(new RouteGenerationResult("{\"placeIds\":[\"b\"]}"));
        runner.runNext();
        verify(catalog).search(eq("парки"),any(),any());
        verify(ai).generateRoute(argThat(r->r.groupInterests().equals(group)),
                argThat(places->places.size()==2));
        verify(apply).apply(eq(1L),contains("\"dgisId\":\"b\""),eq(SelectionMode.AI),isNull(),isNull());
        verifyNoInteractions(profiles);
    }

    @Test
    void hallucinatedIdUsesSameCatalogWithoutSecondPaidCall() {
        when(catalog.search(anyString(), any(), any())).thenReturn(List.of(
                CatalogGenerationTest.place("a", "Музей", "55.790000")));
        when(ai.generateRoute(any(), anyList())).thenReturn(new RouteGenerationResult("{\"placeIds\":[\"fake\"]}"));
        runner.runNext();
        verify(catalog, times(1)).search(anyString(), any(), any());
        verify(ai, times(1)).generateRoute(any(), anyList());
        verify(apply).apply(eq(1L), contains("\"dgisId\":\"a\""), eq(SelectionMode.SERVER_RULES), isNull(), isNull());
    }

    @Test
    void emptyCatalogStopsBeforePaidAiAndWeather() {
        when(catalog.search(anyString(), any(), any())).thenReturn(List.of());
        runner.runNext();
        verify(jobs).fail(eq(1L), contains("NO_CANDIDATES"));
        verifyNoInteractions(ai, weather, apply);
    }

    @Test
    void catalogErrorStopsInsteadOfRetryingPaidSearch() {
        when(catalog.search(anyString(), any(), any())).thenThrow(new ExternalServiceException("TEST_CATALOG_FAILURE"));
        runner.runNext();
        verify(catalog, times(1)).search(anyString(), any(), any());
        verify(jobs).fail(1L, "TEST_CATALOG_FAILURE");
        verifyNoInteractions(ai, weather, apply);
    }

    @Test
    void budgetDenialDoesNotApplyFallback() {
        when(catalog.search(anyString(), any(), any())).thenReturn(List.of(
                CatalogGenerationTest.place("a", "Музей", "55.790000")));
        var error = ProviderBudgetException.disabled();
        when(ai.generateRoute(any(), anyList())).thenThrow(error);
        runner.runNext();
        verify(jobs).fail(1L, error.getMessage());
        verifyNoInteractions(apply);
    }

    @Test
    void visitedIsExcludedAndMandatoryIdIsFetchedAndIncludedEvenIfAiOmitsIt() {
        var a = CatalogGenerationTest.place("a", "Музей А", "55.790000");
        var b = CatalogGenerationTest.place("b", "Музей Б", "55.791000");
        var mandatory = CatalogGenerationTest.place("required", "Музей", "55.790000");
        var r = new RouteGenerationRequest(request.tripId(), request.city(), request.latitude(), request.longitude(),
                request.timezone(), request.startDate(), request.endDate(), request.budget(), request.peopleCount(),
                request.adultsCount(), request.childrenCount(), request.currency(), request.interests(),
                request.preferences(), false, null, new PlanningConstraints(null, null, List.of("required"), false));
        when(jobs.claimNext()).thenReturn(Optional.of(new AiJobService.ClaimedJob(1L,
                json.writeValueAsString(r), 9L)));
        when(catalog.search(anyString(), any(), any())).thenReturn(List.of(a, b));
        when(catalog.byId("required")).thenReturn(Optional.of(mandatory));
        when(jobs.visitedIds(eq(9L), anyCollection())).thenReturn(List.of("a"));
        when(ai.generateRoute(any(), anyList())).thenReturn(new RouteGenerationResult("{\"placeIds\":[\"b\"]}"));
        runner.runNext();
        verify(ai).generateRoute(any(), argThat(places -> places.size() == 2 &&
                places.stream().noneMatch(p -> "a".equals(p.externalId()))));
        verify(apply).apply(eq(1L), contains("\"dgisId\":\"required\""), eq(SelectionMode.AI), isNull(), isNull());
        verify(catalog, times(1)).byId("required");
    }
    @Test
    void partialWorkerFiltersVisitedAndExistingIdsAndNeverCallsFullApply() {
        var existing = CatalogGenerationTest.place("existing", "Музей", "55.790000");
        var visited = CatalogGenerationTest.place("visited", "Музей", "55.790000");
        var fresh = CatalogGenerationTest.place("fresh", "Музей", "55.790000");
        var r = new RouteGenerationRequest(request.tripId(), request.city(), request.latitude(), request.longitude(),
                request.timezone(), request.startDate(), request.endDate(), request.budget(), request.peopleCount(),
                request.adultsCount(), request.childrenCount(), request.currency(), request.interests(),
                request.preferences(), true, null, PlanningConstraints.DEFAULT,
                new RouteGenerationRequest.PartialScope(List.of(42L)));
        when(jobs.claimNext()).thenReturn(Optional.of(new AiJobService.ClaimedJob(1L,
                json.writeValueAsString(r), 9L)));
        when(catalog.search(anyString(), any(), any())).thenReturn(List.of(existing, visited, fresh));
        when(jobs.visitedIds(eq(9L), anyCollection())).thenReturn(List.of("visited"));
        when(jobs.existingCatalogIds(eq(r.tripId()), anyCollection())).thenReturn(List.of("existing"));
        when(ai.generateRoute(any(), anyList())).thenReturn(new RouteGenerationResult("{\"placeIds\":[\"fresh\"]}"));
        runner.runNext();
        verify(ai).generateRoute(any(), argThat(places -> places.size() == 1 && places.getFirst().externalId().equals("fresh")));
        verify(apply).applyPartial(eq(1L), eq(SelectionMode.AI), isNull(),
                argThat(places -> places.size() == 1 && places.getFirst().externalId().equals("fresh")));
        verify(apply, never()).apply(any(), any(), any(), any(), any());
        verify(apply, never()).prepare(any(), any(), any(), any());
    }

    @Test
    void partialFallsBackToAlreadyPaidCandidatesWithoutAdditionalCalls() {
        var fresh = CatalogGenerationTest.place("fresh", "Музей", "55.790000");
        var alternative = CatalogGenerationTest.place("other", "Музей", "55.790000");
        var r = new RouteGenerationRequest(request.tripId(), request.city(), request.latitude(), request.longitude(),
                request.timezone(), request.startDate(), request.endDate(), request.budget(), request.peopleCount(),
                request.adultsCount(), request.childrenCount(), request.currency(), request.interests(),
                request.preferences(), true, null, PlanningConstraints.DEFAULT,
                new RouteGenerationRequest.PartialScope(List.of(42L)));
        when(jobs.claimNext()).thenReturn(Optional.of(new AiJobService.ClaimedJob(1L,
                json.writeValueAsString(r), 9L)));
        when(catalog.search(anyString(), any(), any())).thenReturn(List.of(fresh, alternative));
        when(ai.generateRoute(any(), anyList())).thenReturn(new RouteGenerationResult("{\"placeIds\":[\"fresh\"]}"));
        doThrow(new AiResponseException("NO_SAFE_REPLACEMENT")).when(apply)
                .applyPartial(eq(1L), eq(SelectionMode.AI), isNull(), anyList());
        runner.runNext();
        verify(ai, times(1)).generateRoute(any(), anyList());
        verify(catalog, times(1)).search(anyString(), any(), any());
        verify(apply).applyPartial(eq(1L), eq(SelectionMode.SERVER_RULES), isNull(),
                argThat(places -> places.size() == 2));
        verify(apply, never()).apply(any(), any(), any(), any(), any());
    }

    @Test
    void profileReadOnlyAtDispatchAndRoutedAsMinimalHints() {
        when(jobs.claimNext()).thenReturn(Optional.of(new AiJobService.ClaimedJob(1L,
                json.writeValueAsString(request.withTravelerProfileUsage(true)),9L)));
        when(catalog.search(anyString(),any(),any())).thenReturn(List.of(CatalogGenerationTest.place("a","Музей","55.790000")));
        when(profiles.forAi(9L,request.tripId(),true)).thenReturn(Optional.of(TravelerPreferencesTest.preferences()));
        when(ai.generateRoute(any(),anyList(),any(TravelerPreferences.RouteHints.class)))
                .thenReturn(new RouteGenerationResult("{\"placeIds\":[\"a\"]}"));
        runner.runNext();
        var order=inOrder(catalog,profiles,ai);
        order.verify(catalog).search(anyString(),any(),any());
        order.verify(profiles).forAi(9L,request.tripId(),true);
        order.verify(ai).generateRoute(any(),anyList(),argThat(h->h.favoriteCategories().isEmpty()
                && h.dislikedCategories().contains(TravelerPreferences.Category.SHOPPING)));
        verify(ai,never()).generateRoute(any(),anyList());
    }

    @Test
    void revokedOrSharedProfileUsesOrdinaryRequestWithoutSecondCall() {
        when(jobs.claimNext()).thenReturn(Optional.of(new AiJobService.ClaimedJob(1L,
                json.writeValueAsString(request.withTravelerProfileUsage(true)),9L)));
        when(catalog.search(anyString(),any(),any())).thenReturn(List.of(CatalogGenerationTest.place("a","Музей","55.790000")));
        when(profiles.forAi(9L,request.tripId(),true)).thenReturn(Optional.empty());
        when(ai.generateRoute(any(),anyList())).thenReturn(new RouteGenerationResult("{\"placeIds\":[\"a\"]}"));
        runner.runNext();
        verify(profiles).forAi(9L,request.tripId(),true);
        verify(ai).generateRoute(any(),anyList());verify(ai,never()).generateRoute(any(),anyList(),any());
    }

}
