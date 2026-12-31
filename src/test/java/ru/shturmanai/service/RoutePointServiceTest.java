package ru.shturmanai.service;

import ru.shturmanai.ai.TransportMode;
import ru.shturmanai.dto.request.UpdateTransportRequest;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.PointType;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RoutePointServiceTest {

    private static final long USER_ID = 7L;
    private static final long TRIP_ID = 1L;
    private static final long POINT_ID = 42L;

    @Mock private TripService tripService;
    @Mock private RoutePointRepository routePointRepository;
    @Mock private DayPlanRepository dayPlanRepository;
    @Mock private BudgetRecalculator budgetRecalculator;

    @InjectMocks private RoutePointService service;

    private Trip trip;
    private RoutePoint point;

    @BeforeEach
    void setUp() {
        trip = new Trip();
        trip.setId(TRIP_ID);

        point = new RoutePoint();
        point.setId(POINT_ID);
        point.setDayPlanId(11L);
        point.setType(PointType.ATTRACTION);
        point.setName("Музей");
        point.setCostEstimate(BigDecimal.ZERO);
        point.setOrderIndex(2);
        point.setSource(ru.shturmanai.entity.PointSource.AI);
        point.setCreatedAt(LocalDateTime.of(2026, 11, 1, 10, 0));
        point.setUpdatedAt(LocalDateTime.of(2026, 11, 1, 10, 0));
        point.setTransportMode(TransportMode.WALK);
        point.setTransportMinutes(10);
        point.setTransportCost(BigDecimal.ZERO);
        point.setTransportNote("рядом");
    }

    private void allowPoint() {
        when(routePointRepository.findById(POINT_ID)).thenReturn(Optional.of(point));
        when(dayPlanRepository.findByIdAndTripId(point.getDayPlanId(), TRIP_ID))
                .thenReturn(Optional.of(new DayPlan()));
        when(routePointRepository.saveAndFlush(any(RoutePoint.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void staleTransportVersionRejectsEditAndClear() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);
        assertThatThrownBy(() -> service.updateTransport(USER_ID,TRIP_ID,POINT_ID,
                new UpdateTransportRequest(TransportMode.WALK,10,BigDecimal.ZERO,null,999L)))
                .isInstanceOf(ru.shturmanai.exception.RouteChangedException.class);
        assertThatThrownBy(() -> service.updateTransport(USER_ID,TRIP_ID,POINT_ID,
                new UpdateTransportRequest(null,null,null,null,999L)))
                .isInstanceOf(ru.shturmanai.exception.RouteChangedException.class);
        verify(routePointRepository,never()).saveAndFlush(any(RoutePoint.class));
    }

    @Test
    @DisplayName("Правка дороги сохраняется и пересчитывает бюджет")
    void updatesTransportAndRecalculatesBudget() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);
        allowPoint();

        PointResponse response = service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.METRO, 15, new BigDecimal("60.00"), " фиолетовая ветка "));

        assertThat(response.transportFromPrevious()).isNotNull();
        assertThat(response.transportFromPrevious().mode()).isEqualTo("METRO");
        assertThat(response.transportFromPrevious().minutes()).isEqualTo(15);
        assertThat(response.transportFromPrevious().cost()).isEqualByComparingTo("60.00");
        assertThat(response.transportFromPrevious().note()).isEqualTo("фиолетовая ветка");
        verify(budgetRecalculator).recalculate(TRIP_ID, false);
    }

    @Test
    @DisplayName("mode = null убирает участок дороги и пересчитывает бюджет")
    void clearsTransportWhenModeIsNull() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);
        allowPoint();

        PointResponse response = service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(null, 99, new BigDecimal("999"), "забытое"));

        assertThat(response.transportFromPrevious()).isNull();
        verify(budgetRecalculator).recalculate(TRIP_ID, false);
    }

    @Test
    @DisplayName("Нулевой mode без времени в пути отклоняется")
    void rejectsMissingMinutes() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);

        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.BUS, null, BigDecimal.ZERO, null)))
                .isInstanceOf(BadRequestException.class);
        verify(routePointRepository, never()).findById(any());
    }

    @Test
    @DisplayName("Время в пути вне диапазона 1-480 минут отклоняется")
    void rejectsMinutesOutOfRange() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);

        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.WALK, 0, BigDecimal.ZERO, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("от 1 до 480");
        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.TRAIN, 481, BigDecimal.ZERO, null)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("Отрицательная цена проезда отклоняется")
    void rejectsNegativeCost() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);

        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.TAXI, 20, new BigDecimal("-5"), null)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("Заметка длиннее 255 символов отклоняется")
    void rejectsLongNote() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);

        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.WALK, 10, BigDecimal.ZERO, "а".repeat(256))))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("Точка из чужой поездки не находится")
    void rejectsPointFromAnotherTrip() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);
        when(routePointRepository.findById(POINT_ID)).thenReturn(Optional.of(point));
        when(dayPlanRepository.findByIdAndTripId(point.getDayPlanId(), TRIP_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.WALK, 10, BigDecimal.ZERO, null)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("Неизвестная точка не находится")
    void rejectsUnknownPoint() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);
        when(routePointRepository.findById(POINT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.clearTransport(USER_ID, TRIP_ID, POINT_ID))
                .isInstanceOf(NotFoundException.class);
        verify(budgetRecalculator, never()).recalculate(any(), eq(false));
    }

    @Test
    @DisplayName("Статус поездки без правки маршрута блокирует изменение")
    void rejectsNonEditableStatus() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID))
                .thenThrow(new BusinessRuleException("В статусе COMPLETED маршрут редактировать нельзя"));

        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.WALK, 10, BigDecimal.ZERO, null)))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("Первой точке дня без дороги участок добавить нельзя")
    void rejectsFirstPointWithoutLeg() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);
        point.setOrderIndex(1);
        point.setTransportMode(null);
        point.setTransportMinutes(null);
        point.setTransportCost(null);
        point.setTransportNote(null);
        when(routePointRepository.findById(POINT_ID)).thenReturn(Optional.of(point));
        when(dayPlanRepository.findByIdAndTripId(point.getDayPlanId(), TRIP_ID))
                .thenReturn(Optional.of(new DayPlan()));

        assertThatThrownBy(() -> service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.METRO, 15, new BigDecimal("60"), null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("первой точки");
    }

    @Test
    @DisplayName("Точка из 2ГИС без дороги может получить участок, время округляется до копеек")
    void addsLegToExternalPoint() {
        when(tripService.lockOwnedEditable(USER_ID, TRIP_ID)).thenReturn(trip);
        point.setOrderIndex(3);
        point.setTransportMode(null);
        when(routePointRepository.findById(POINT_ID)).thenReturn(Optional.of(point));
        when(dayPlanRepository.findByIdAndTripId(point.getDayPlanId(), TRIP_ID))
                .thenReturn(Optional.of(new DayPlan()));
        when(routePointRepository.saveAndFlush(any(RoutePoint.class))).thenAnswer(inv -> inv.getArgument(0));

        PointResponse response = service.updateTransport(USER_ID, TRIP_ID, POINT_ID,
                new UpdateTransportRequest(TransportMode.BUS, 12, new BigDecimal("55"), null));

        assertThat(response.transportFromPrevious()).isNotNull();
        assertThat(response.transportFromPrevious().mode()).isEqualTo("BUS");
        assertThat(response.transportFromPrevious().cost()).isEqualByComparingTo("55.00");
        verify(budgetRecalculator).recalculate(TRIP_ID, false);
    }
}
