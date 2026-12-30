package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.ai.BookingWindow;
import ru.shturmanai.ai.TripLogistics;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.*;
import ru.shturmanai.repository.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Service
public class BookingService {
    private final TripService trips;
    private final TripRepository tripRepository;
    private final RoutePointRepository points;
    private final DayPlanRepository days;
    private final AiGenerationJobRepository jobs;
    private final ExpenseRepository expenses;
    private final AuditService audit;

    public BookingService(TripService trips, TripRepository tripRepository, RoutePointRepository points,
                          DayPlanRepository days, AiGenerationJobRepository jobs, ExpenseRepository expenses,
                          AuditService audit) {
        this.trips = trips; this.tripRepository = tripRepository; this.points = points;
        this.days = days; this.jobs = jobs; this.expenses = expenses; this.audit = audit;
    }

    public record Update(Long expectedRouteVersion, BookingDetails booking, Boolean confirmRelease) {}
    public record LogisticsUpdate(Long expectedRouteVersion, LogisticsBookings.Target target,
                                  BookingDetails booking, Boolean confirmRelease) {}
    public record PointBooking(Long pointId, Long dayId, LocalDate date, String place, BudgetArticleKind article,
                               BookingWindow window, BookingDetails booking, BigDecimal linkedExpensesRub,
                               boolean articleSettled, boolean paymentNeedsReview) {}
    public record Result(Long tripId, Long routeVersion, List<PointBooking> points, List<LogisticsBookings.Entry> logistics) {}

    @Transactional(readOnly = true)
    public Result get(Long owner, Long tripId) {
        return result(trips.requireOwner(owner, tripId));
    }

    @Transactional
    public Result savePoint(Long owner, Long tripId, Long pointId, BudgetArticleKind article, Update update) {
        if (update == null || article == null) throw new BadRequestException("Укажи статью и тело запроса");
        Trip trip = lock(owner, tripId, update.expectedRouteVersion());
        RoutePoint point = points.findById(pointId).orElseThrow(() -> new NotFoundException("Точка не найдена"));
        days.findByIdAndTripId(point.getDayPlanId(), tripId).orElseThrow(() -> new NotFoundException("Точка не найдена"));
        BookingDetails old = point.booking(article);
        requireRelease(old, update.booking(), update.confirmRelease());
        if (Objects.equals(old, update.booking())) return result(trip);
        if (update.booking() != null) {
            requireQuantity(trip, update.booking());
            try {
                var ordered = points.findByDayPlanIdOrderByOrderIndex(point.getDayPlanId());
                BookingWindow.of(point, previous(ordered, point), article);
            } catch (IllegalArgumentException ex) { throw new BadRequestException(ex.getMessage()); }
        }
        // Не связываем бронь с pinned: снятие брони не снимает другие независимые защиты.
        point.setBooking(article, update.booking());
        points.saveAndFlush(point);
        touch(trip);
        audit.recordRequired(owner, AuditEvent.ActorType.USER, update.booking() == null ? "BOOKING_RELEASED" : "BOOKING_SAVED",
                "TRIP", tripId, Map.of("pointId", pointId, "article", article.name()));
        return result(trip);
    }

    @Transactional
    public Result saveLogistics(Long owner, Long tripId, LogisticsUpdate update) {
        if (update == null || update.target() == null) throw new BadRequestException("Укажи цель бронирования");
        Trip trip = lock(owner, tripId, update.expectedRouteVersion());
        var old = LogisticsBookings.read(trip.getLogisticsBookings()).stream()
                .filter(e -> e.target().equals(update.target())).map(LogisticsBookings.Entry::booking).findFirst().orElse(null);
        requireRelease(old, update.booking(), update.confirmRelease());
        if (Objects.equals(old, update.booking())) return result(trip);
        if (update.booking() != null) {
            requireQuantity(trip, update.booking());
            try { update.target().validate(TripLogistics.read(trip.getLogistics()), trip.getArrivalTime(), trip.getDepartureTime()); }
            catch (IllegalArgumentException ex) { throw new BadRequestException(ex.getMessage()); }
        }
        trip.setLogisticsBookings(LogisticsBookings.update(trip.getLogisticsBookings(), update.target(), update.booking()));
        touch(trip);
        audit.recordRequired(owner, AuditEvent.ActorType.USER, update.booking() == null ? "BOOKING_RELEASED" : "BOOKING_SAVED",
                "TRIP", tripId, Map.of("scope", update.target().scope().name()));
        return result(trip);
    }

    private Trip lock(Long owner, Long tripId, Long version) {
        Trip trip = trips.lockOwnedEditable(owner, tripId);
        CatalogPointService.checkVersion(trip, version);
        if (jobs.existsByTripIdAndStatusIn(tripId, List.of(AiJobStatus.PENDING, AiJobStatus.RUNNING)))
            throw new ConflictException("Дождись завершения генерации перед изменением брони");
        return trip;
    }

    static void requireRelease(BookingDetails old, BookingDetails next, Boolean confirmed) {
        if (old != null && (next == null || old.status() == BookingDetails.Status.PURCHASED
                && next.status() != BookingDetails.Status.PURCHASED) && !Boolean.TRUE.equals(confirmed))
            throw new ConflictException("Подтверди снятие брони или изменение статуса оплаченного билета");
    }

    private static void requireQuantity(Trip trip, BookingDetails value) {
        if (value.quantity() > trip.getPeopleCount())
            throw new BadRequestException("Количество билетов или мест превышает состав группы");
    }

    private void touch(Trip trip) {
        trip.touchRoute();
        tripRepository.saveAndFlush(trip);
    }

    private Result result(Trip trip) {
        var all = points.findByDayPlanTripIdOrderByOrder(trip.getId());
        var byDay = new HashMap<Long, List<RoutePoint>>();
        for (var p : all) byDay.computeIfAbsent(p.getDayPlanId(), ignored -> new ArrayList<>()).add(p);
        var dates = new HashMap<Long, LocalDate>();
        for (var day : days.findByTripIdOrderByDayNumber(trip.getId())) dates.put(day.getId(), day.getDate());
        var ledger = expenses.findByTripIdOrderByCreatedAtDesc(trip.getId());
        List<PointBooking> view = new ArrayList<>();
        for (var p : all) if (p.hasBooking()) {
            for (var kind : BudgetArticleKind.values()) {
                var booking = p.booking(kind);
                if (booking == null) continue;
                BigDecimal fact = BigDecimal.ZERO.setScale(2);
                boolean settled = false;
                for (var e : ledger) if (Objects.equals(e.getRoutePointId(), p.getId()) && e.getArticleKind() == kind
                        && e.getCategory() == BudgetMath.categoryOf(p, kind) && "RUB".equals(e.getCurrency())) {
                    fact = fact.add(e.getAmount());
                    settled |= e.isSettlesArticle();
                }
                var window = BookingWindow.of(p, previous(byDay.get(p.getDayPlanId()), p), kind);
                view.add(new PointBooking(p.getId(), p.getDayPlanId(), dates.get(p.getDayPlanId()), p.getName(), kind,
                        window, booking, fact, settled, booking.status() == BookingDetails.Status.PURCHASED && !settled));
            }
        }
        return new Result(trip.getId(), trip.getVersion(), List.copyOf(view), LogisticsBookings.read(trip.getLogisticsBookings()));
    }

    private static RoutePoint previous(List<RoutePoint> ordered, RoutePoint point) {
        for (int i = 1; i < ordered.size(); i++)
            if (Objects.equals(ordered.get(i).getId(), point.getId())) return ordered.get(i - 1);
        return null;
    }
}
