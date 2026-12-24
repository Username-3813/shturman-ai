package ru.shturmanai.service;

import org.junit.jupiter.api.BeforeEach;
import ru.shturmanai.dto.request.CreateTripRequest;
import ru.shturmanai.dto.request.UpdateTripRequest;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.integration.geocoding.GeocodingClient;
import ru.shturmanai.integration.geocoding.GeocodeResult;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.TripRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TripServiceTest {

    @Mock private TripRepository tripRepository;
    @Mock private DayPlanRepository dayPlanRepository;
    @Mock private GeocodingClient geocodingClient;
    @Mock private BudgetRecalculator budgetRecalculator;
    @Mock private ru.shturmanai.service.TripAccessService accessService;
    @Mock private ru.shturmanai.service.SettingsService settingsService;
    @Mock private TravelerProfileService profiles;

    private TripService tripService;

    @BeforeEach
    void initService() {
        tripService = new TripService(tripRepository, dayPlanRepository, geocodingClient,
                budgetRecalculator, accessService, settingsService, profiles);
        org.mockito.Mockito.lenient().when(accessService.readable(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong()))
                .thenAnswer(inv -> {
                    Trip t = tripRepository.findById(inv.getArgument(1)).orElse(null);
                    if (t == null || !t.getOwnerId().equals(inv.getArgument(0))) {
                        throw new NotFoundException("Поездка не найдена");
                    }
                    return t;
                });
        org.mockito.Mockito.lenient().when(accessService.editable(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong()))
                .thenAnswer(inv -> {
                    Trip t = tripRepository.findById(inv.getArgument(1)).orElse(null);
                    if (t == null || !t.getOwnerId().equals(inv.getArgument(0))) {
                        throw new NotFoundException("Поездка не найдена");
                    }
                    return t;
                });
        org.mockito.Mockito.lenient().when(settingsService.getInt(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt())).thenAnswer(inv -> inv.getArgument(1));
    }

    private GeocodeResult kazanGeo() {
        return new GeocodeResult("Казань", new BigDecimal("55.796289"), new BigDecimal("49.108795"), "Europe/Moscow");
    }

    private Trip newTrip(Long id, TripStatus status, long version) {
        Trip trip = new Trip();
        trip.setId(id);
        trip.setOwnerId(7L);
        trip.setTitle("Поездка");
        trip.setCity("Казань");
        trip.setCityLatitude(new BigDecimal("55.796289"));
        trip.setCityLongitude(new BigDecimal("49.108795"));
        trip.setCityTimezone("Europe/Moscow");
        trip.setStartDate(LocalDate.of(2026, 10, 10));
        trip.setEndDate(LocalDate.of(2026, 10, 12));
        trip.setBudget(new BigDecimal("30000.00"));
        trip.setPeopleCount(2);
        trip.setStatus(status);
        trip.setVersion(version);
        return trip;
    }

    @Test
    @DisplayName("создаёт поездку со статусом DRAFT")
    void createsDraft() {
        when(geocodingClient.geocode("Казань")).thenReturn(kazanGeo());
        when(tripRepository.save(any())).thenAnswer(inv -> { Trip t = inv.getArgument(0); t.setId(1L); return t; });
        CreateTripRequest req = new CreateTripRequest("Выходные", "Казань", LocalDate.of(2026, 10, 10), LocalDate.of(2026, 10, 12),
                new BigDecimal("30000"), 2, 2, 0, "RUB", null, null, null, List.of("история"));
        Trip result = tripService.create(7L, req);
        assertThat(result.getStatus()).isEqualTo(TripStatus.DRAFT);
        assertThat(result.getInterests()).containsExactly("история");
        org.mockito.Mockito.verifyNoInteractions(profiles);
    }

    private ru.shturmanai.ai.TravelerPreferences tripDefaults() {
        return new ru.shturmanai.ai.TravelerPreferences(List.of(ru.shturmanai.ai.TravelerPreferences.Category.MUSEUMS),
                List.of(),ru.shturmanai.ai.Pace.SLOW,ru.shturmanai.ai.TravelerPreferences.TransportPreference.WALK,
                4,45,null,null,List.of(),null,null).validated();
    }

    @Test
    void explicitProfileDefaultsFillMissingTripFields() {
        when(geocodingClient.geocode("Казань")).thenReturn(kazanGeo());
        when(tripRepository.save(any())).thenAnswer(inv->inv.getArgument(0));
        when(profiles.defaults(7L)).thenReturn(tripDefaults());
        var request=new CreateTripRequest("Выходные","Казань",LocalDate.of(2027,5,10),LocalDate.of(2027,5,11),
                new BigDecimal("10000"),1,1,0,"RUB",null,null,null,null,true,null);
        var trip=tripService.create(7L,request);
        assertThat(trip.getPace()).isEqualTo(ru.shturmanai.ai.Pace.SLOW);
        assertThat(trip.getTransportPreference()).isEqualTo("WALK");
        assertThat(trip.getMaxDailyWalkingKm()).isEqualTo(4);
        assertThat(trip.getInterests()).containsExactly("музеи");
    }

    @Test
    void explicitTripFieldsIncludingEmptyInterestsOverrideProfileDefaults() {
        when(geocodingClient.geocode("Казань")).thenReturn(kazanGeo());
        when(tripRepository.save(any())).thenAnswer(inv->inv.getArgument(0));
        when(profiles.defaults(7L)).thenReturn(tripDefaults());
        var request=new CreateTripRequest("Выходные","Казань",LocalDate.of(2027,5,10),LocalDate.of(2027,5,11),
                new BigDecimal("10000"),1,1,0,"RUB",ru.shturmanai.ai.Pace.INTENSE,"TAXI",null,List.of(),true,12);
        var trip=tripService.create(7L,request);
        assertThat(trip.getPace()).isEqualTo(ru.shturmanai.ai.Pace.INTENSE);
        assertThat(trip.getTransportPreference()).isEqualTo("TAXI");
        assertThat(trip.getMaxDailyWalkingKm()).isEqualTo(12);
        assertThat(trip.getInterests()).isEmpty();
    }

    @Test
    @DisplayName("бросает BadRequest если endDate раньше startDate")
    void endDateBeforeStart() {
        CreateTripRequest req = new CreateTripRequest("Поездка", "Казань", LocalDate.of(2026, 10, 12), LocalDate.of(2026, 10, 10),
                new BigDecimal("30000"), 1, 1, 0, "RUB", null, null, null, List.of());
        assertThatThrownBy(() -> tripService.create(7L, req))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("окончания");
    }

    @Test
    @DisplayName("READY → ACTIVE разрешён")
    void readyToActive() {
        Trip trip = newTrip(1L, TripStatus.READY, 0L);
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        when(tripRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateTripRequest req = new UpdateTripRequest(null, null, null, null, null, null, null, null, null, null, null, null, null, TripStatus.ACTIVE, 0L);
        assertThat(tripService.update(7L, 1L, req).getStatus()).isEqualTo(TripStatus.ACTIVE);
    }

    @Test
    @DisplayName("DRAFT → ACTIVE запрещён")
    void draftToActiveForbidden() {
        Trip trip = newTrip(1L, TripStatus.DRAFT, 0L);
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        UpdateTripRequest req = new UpdateTripRequest(null, null, null, null, null, null, null, null, null, null, null, null, null, TripStatus.ACTIVE, 0L);
        assertThatThrownBy(() -> tripService.update(7L, 1L, req))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Недопустимый переход");
    }

    @Test
    @DisplayName("Conflict при устаревшей version")
    void staleVersion() {
        Trip trip = newTrip(1L, TripStatus.READY, 5L);
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        UpdateTripRequest req = new UpdateTripRequest("Новое", null, null, null, null, null, null, null, null, null, null, null, null, null, 4L);
        assertThatThrownBy(() -> tripService.update(7L, 1L, req))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("NotFoundException если не владелец")
    void notOwner() {
        Trip trip = newTrip(1L, TripStatus.READY, 0L);
        trip.setOwnerId(99L);
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        assertThatThrownBy(() -> tripService.getOwned(7L, 1L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("недопустимое поле сортировки → BadRequest")
    void invalidSortField() {
        assertThatThrownBy(() -> tripService.list(7L, 0, 10, "evilField,asc"))
                .isInstanceOf(BadRequestException.class);
    }
}
