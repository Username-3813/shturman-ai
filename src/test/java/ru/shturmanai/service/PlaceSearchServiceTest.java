package ru.shturmanai.service;

import ru.shturmanai.dto.request.AddPlaceRequest;
import ru.shturmanai.dto.response.PlaceResponse;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.exception.TooManyRequestsException;
import ru.shturmanai.integration.catalog.CatalogPlace;
import ru.shturmanai.integration.catalog.DgisCatalogClient;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlaceSearchServiceTest {

    @Mock private TripService tripService;
    @Mock private DayPlanRepository dayPlanRepository;
    @Mock private RoutePointRepository routePointRepository;
    @Mock private DgisCatalogClient catalogClient;
    @Mock private BudgetRecalculator budgetRecalculator;
    @Mock private ru.shturmanai.repository.AiGenerationJobRepository jobs;
    @Mock private ru.shturmanai.repository.TripRepository tripRepository;
    @Mock private ru.shturmanai.service.quota.QuotaService quotaService;
    @Mock private ru.shturmanai.service.SwitchService switchService;

    private PlaceSearchService service;
    private CatalogPointWriter writer;

    private Trip trip;

    @BeforeEach
    void setUp() {
        var profiles=org.mockito.Mockito.mock(PlannerProfileService.class);
        org.mockito.Mockito.lenient().when(profiles.current()).thenReturn(ru.shturmanai.ai.PlannerProfile.DEFAULT);
        writer = new CatalogPointWriter(tripService, routePointRepository, dayPlanRepository,
                new ru.shturmanai.ai.ServerRulesRouteBuilder(), budgetRecalculator,
                tools.jackson.databind.json.JsonMapper.builder().build(),profiles,jobs,tripRepository);
        service = new PlaceSearchService(tripService, dayPlanRepository, routePointRepository,
                catalogClient, writer, quotaService, switchService, 10, 6);
        trip = new Trip();
        trip.setId(1L);
        trip.setOwnerId(7L);
        trip.setVersion(1L);
        trip.setTitle("Казань");
        trip.setCity("Казань");
        trip.setCityLatitude(new BigDecimal("55.796289"));
        trip.setCityLongitude(new BigDecimal("49.108795"));
        trip.setStatus(TripStatus.DRAFT);
        trip.setCityTimezone("Europe/Moscow");
        trip.setStartDate(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Moscow")).plusDays(2));
        trip.setEndDate(trip.getStartDate().plusDays(2));
    }

    private CatalogPlace place(String name, List<String> rubrics) {
        return new CatalogPlace("100500", name, "ул. Кремлёвская, 1",
                new BigDecimal("55.796289"), new BigDecimal("49.108795"),
                new BigDecimal("4.5"), 1000, rubrics,
                List.of("https://photo.example/1.jpg"), "sight");
    }

    @Nested
    class Search {

        @Test
        @DisplayName("маппит результаты 2ГИС в PlaceResponse")
        void mapsResults() {
            when(tripService.getOwned(7L, 1L)).thenReturn(trip);
            when(catalogClient.search("музей", trip.getCityLatitude(), trip.getCityLongitude()))
                    .thenReturn(List.of(place("Казанский кремль", List.of("Музеи"))));

            List<PlaceResponse> result = service.search(7L, 1L, " музей ");

            assertThat(result).hasSize(1);
            assertThat(result.get(0).name()).isEqualTo("Казанский кремль");
            assertThat(result.get(0).rating()).isEqualByComparingTo("4.5");
            assertThat(result.get(0).photos()).containsExactly("https://photo.example/1.jpg");
        }

        @Test
        @DisplayName("короткий запрос → BadRequestException")
        void tooShortQuery() {
            when(tripService.getOwned(7L, 1L)).thenReturn(trip);
            assertThatThrownBy(() -> service.search(7L, 1L, "м"))
                    .isInstanceOf(BadRequestException.class);
            verify(catalogClient, never()).search(anyString(), any(), any());
        }

        @Test
        @DisplayName("длинный запрос → BadRequestException")
        void tooLongQuery() {
            when(tripService.getOwned(7L, 1L)).thenReturn(trip);
            assertThatThrownBy(() -> service.search(7L, 1L, "м".repeat(121)))
                    .isInstanceOf(BadRequestException.class);
        }
    }

    @Nested
    class Photos {

        @Test
        @DisplayName("строит запрос «город, адрес» и берёт координаты точки")
        void buildsQueryFromAddress() {
            RoutePoint point = new RoutePoint();
            point.setId(20L);
            point.setDayPlanId(10L);
            point.setName("Казанский кремль");
            point.setAddress("ул. Кремлёвская, 1");
            point.setLatitude(new BigDecimal("55.79"));
            point.setLongitude(new BigDecimal("49.10"));

            DayPlan day = new DayPlan();
            day.setId(10L);
            day.setTripId(1L);

            when(tripService.getOwned(7L, 1L)).thenReturn(trip);
            when(routePointRepository.findById(20L)).thenReturn(Optional.of(point));
            when(dayPlanRepository.findById(10L)).thenReturn(Optional.of(day));
            when(catalogClient.photos("Казань, ул. Кремлёвская, 1",
                    new BigDecimal("55.79"), new BigDecimal("49.10")))
                    .thenReturn(List.of("https://p/1.jpg", "https://p/2.jpg"));

            var response = service.photos(7L, 1L, 20L);
            assertThat(response.pointId()).isEqualTo(20L);
            assertThat(response.photos()).containsExactly("https://p/1.jpg", "https://p/2.jpg");
        }

        @Test
        @DisplayName("точка другого дня/поездки → NotFoundException")
        void foreignPoint() {
            RoutePoint foreign = new RoutePoint();
            foreign.setId(20L);
            foreign.setDayPlanId(10L);
            DayPlan day = new DayPlan();
            day.setId(10L);
            day.setTripId(99L);

            when(tripService.getOwned(7L, 1L)).thenReturn(trip);
            when(routePointRepository.findById(20L)).thenReturn(Optional.of(foreign));
            when(dayPlanRepository.findById(10L)).thenReturn(Optional.of(day));

            assertThatThrownBy(() -> service.photos(7L, 1L, 20L))
                    .isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    class AddPlace {

        private DayPlan day;

        @BeforeEach
        void setUpDay() {
            day = new DayPlan();
            day.setId(10L);
            day.setTripId(1L);
            day.setDayNumber(2);
            day.setDate(trip.getStartDate().plusDays(1));
        }

        private AddPlaceRequest request() {
            return new AddPlaceRequest("100500",1L,java.time.LocalTime.of(10,0),
                    java.time.LocalTime.of(11,0),true,false);
        }

        @Test
        @DisplayName("добавляет подтверждённое посещение с фиксированным временем и пересчётом бюджета")
        void addsPoint() {
            when(tripService.getOwnedEditable(7L, 1L)).thenReturn(trip);
            when(tripService.lockOwnedEditable(7L, 1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L, 1L)).thenReturn(Optional.of(day));
            when(catalogClient.byId("100500")).thenReturn(Optional.of(place("Казанский кремль", List.of("Музеи"))));
            when(routePointRepository.save(any(RoutePoint.class)))
                    .thenAnswer(invocation -> {
                        RoutePoint saved = invocation.getArgument(0);
                        saved.setId(99L);
                        saved.setCreatedAt(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
                        saved.setUpdatedAt(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
                        return saved;
                    });

            var result=service.addPlaceToDay(7L,1L,10L,request());
            PointResponse response=result.point();

            ArgumentCaptor<RoutePoint> captor = ArgumentCaptor.forClass(RoutePoint.class);
            verify(routePointRepository).save(captor.capture());
            RoutePoint saved = captor.getValue();
            assertThat(saved.getDayPlanId()).isEqualTo(10L);
            assertThat(saved.getName()).isEqualTo("Казанский кремль");
            assertThat(saved.getAddress()).isEqualTo("ул. Кремлёвская, 1");
            assertThat(saved.getSource()).isEqualTo(PointSource.EXTERNAL);
            assertThat(saved.getType()).isEqualTo(PointType.ATTRACTION);
            assertThat(saved.getOrderIndex()).isEqualTo(1);
            assertThat(saved.getStartTime()).isEqualTo(java.time.LocalTime.of(10,0));
            assertThat(saved.isFixedTime()).isTrue();
            assertThat(result.warnings()).contains("OPENING_HOURS_UNVERIFIED","VISIT_PRICE_UNKNOWN");
            assertThat(saved.getCostEstimate()).isNull();
            assertThat(saved.getLatitude().scale()).isLessThanOrEqualTo(6);
            assertThat(response.name()).isEqualTo("Казанский кремль");
            assertThat(response.dgisId()).isEqualTo("100500");
            assertThat(response.catalogVerifiedAt()).isNotNull();
            assertThat(response.latitude()).isEqualByComparingTo("55.796289");
            verify(budgetRecalculator).recalculate(1L, false);
        }

        @Test
        @DisplayName("день из другой поездки → NotFoundException")
        void foreignDay() {
            when(tripService.getOwnedEditable(7L, 1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L, 1L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.addPlaceToDay(7L, 1L, 10L, request()))
                    .isInstanceOf(NotFoundException.class);
        }

        @Test
        @DisplayName("день отдыха нельзя заполнить через поиск: без запроса к каталогу")
        void restDayRejectsBeforeCatalogCall() {
            day.setDate(trip.getStartDate().plusDays(1));
            trip.setRestDays(List.of(day.getDate()));
            when(tripService.getOwnedEditable(7L, 1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L, 1L)).thenReturn(Optional.of(day));

            assertThatThrownBy(() -> service.addPlaceToDay(7L, 1L, 10L, request()))
                    .isInstanceOf(ru.shturmanai.exception.ConflictException.class);
            verify(catalogClient, never()).byId(anyString());
            verify(tripService, never()).lockOwnedEditable(7L, 1L);
        }

        @Test
        @DisplayName("без ID нельзя добавлять посещение и обращаться к 2ГИС")
        void missingId() {
            when(tripService.getOwnedEditable(7L,1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L,1L)).thenReturn(Optional.of(day));
            var invalid=new AddPlaceRequest(null,1L,java.time.LocalTime.of(10,0),java.time.LocalTime.of(11,0),true,false);
            assertThatThrownBy(()->service.addPlaceToDay(7L,1L,10L,invalid)).isInstanceOf(BadRequestException.class);
            verify(catalogClient,never()).byId(anyString());
            verify(routePointRepository,never()).save(any(RoutePoint.class));
        }

        @Test
        void staleVersionRejectedBeforeCatalog() {
            when(tripService.getOwnedEditable(7L,1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L,1L)).thenReturn(Optional.of(day));
            trip.setVersion(2L);
            assertThatThrownBy(()->service.addPlaceToDay(7L,1L,10L,request()))
                    .isInstanceOf(ru.shturmanai.exception.RouteChangedException.class);
            verify(catalogClient,never()).byId(anyString());
        }

        @Test
        void activeJobRejectedBeforeCatalog() {
            when(tripService.getOwnedEditable(7L,1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L,1L)).thenReturn(Optional.of(day));
            when(jobs.existsByTripIdAndStatusIn(1L,List.of(ru.shturmanai.entity.AiJobStatus.PENDING,
                    ru.shturmanai.entity.AiJobStatus.RUNNING))).thenReturn(true);
            assertThatThrownBy(()->service.addPlaceToDay(7L,1L,10L,request()))
                    .isInstanceOf(ru.shturmanai.exception.ConflictException.class);
            verify(catalogClient,never()).byId(anyString());
        }

        @Test
        void rejectsMismatchingCatalogId() {
            when(tripService.getOwnedEditable(7L,1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L,1L)).thenReturn(Optional.of(day));
            var other=new CatalogPlace("different-id","Другое место","Адрес",trip.getCityLatitude(),trip.getCityLongitude(),
                    null,null,List.of("Музеи"),List.of(),"branch");
            when(catalogClient.byId("100500")).thenReturn(Optional.of(other));
            assertThatThrownBy(()->service.addPlaceToDay(7L,1L,10L,request())).isInstanceOf(NotFoundException.class);
            verify(routePointRepository,never()).save(any(RoutePoint.class));
        }

        @Test
        void visitedPlaceRequiresConsentBeforeCatalog() {
            when(tripService.getOwnedEditable(7L,1L)).thenReturn(trip);
            when(dayPlanRepository.findByIdAndTripId(10L,1L)).thenReturn(Optional.of(day));
            when(routePointRepository.findVisitedIds(7L,List.of("100500"))).thenReturn(List.of("100500"));
            assertThatThrownBy(()->service.addPlaceToDay(7L,1L,10L,request()))
                    .isInstanceOf(ru.shturmanai.exception.ConflictException.class);
            verify(catalogClient,never()).byId(anyString());
        }

    }

    @Test
    @DisplayName("mapType: рубрики → FOOD / ATTRACTION / WALK / SHOPPING / EVENT / CUSTOM")
    void mapTypeByRubrics() {
        assertThat(PlaceSearchService.mapType(List.of("Кафе и рестораны"))).isEqualTo(PointType.FOOD);
        assertThat(PlaceSearchService.mapType(List.of("Музеи"))).isEqualTo(PointType.ATTRACTION);
        assertThat(PlaceSearchService.mapType(List.of("Парки и скверы"))).isEqualTo(PointType.WALK);
        assertThat(PlaceSearchService.mapType(List.of("Торговые центры"))).isEqualTo(PointType.SHOPPING);
        assertThat(PlaceSearchService.mapType(List.of("Аквапарки"))).isEqualTo(PointType.EVENT);
        assertThat(PlaceSearchService.mapType(List.of("Неизвестная рубрика"))).isEqualTo(PointType.CUSTOM);
        assertThat(PlaceSearchService.mapType(null)).isEqualTo(PointType.CUSTOM);
        assertThat(PlaceSearchService.mapType(List.of())).isEqualTo(PointType.CUSTOM);
    }

    @Test
    @DisplayName("rate limit: при лимите 1 запрос/мин второй запрос → TooManyRequestsException")
    void rateLimitsSearch() {
        PlaceSearchService strict = new PlaceSearchService(tripService, dayPlanRepository,
                routePointRepository, catalogClient, writer, quotaService, switchService, 1, 6);
        when(tripService.getOwned(7L, 1L)).thenReturn(trip);
        when(tripService.getOwned(7L, 2L)).thenReturn(trip);
        when(catalogClient.search(anyString(), any(), any())).thenReturn(List.of());

        strict.search(7L, 1L, "музей");
        assertThatThrownBy(() -> strict.search(7L, 2L, "музей"))
                .isInstanceOf(TooManyRequestsException.class);
    }
}
