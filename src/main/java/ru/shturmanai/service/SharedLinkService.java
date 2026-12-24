package ru.shturmanai.service;

import ru.shturmanai.dto.response.GuestTripResponse;
import ru.shturmanai.dto.response.ShareLinkResponse;
import ru.shturmanai.entity.BudgetSnapshot;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.SharedLink;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.SharedLinkRepository;
import ru.shturmanai.repository.TripRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class SharedLinkService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String LINK_NOT_FOUND = "Ссылка не найдена или больше не действует";

    private final SharedLinkRepository sharedLinkRepository;
    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final TripService tripService;
    private final BudgetRecalculator budgetRecalculator;
    private final JsonMapper jsonMapper;
    private final String publicBaseUrl;

    public SharedLinkService(SharedLinkRepository sharedLinkRepository,
                             TripRepository tripRepository,
                             DayPlanRepository dayPlanRepository,
                             RoutePointRepository routePointRepository,
                             TripService tripService,
                             BudgetRecalculator budgetRecalculator,
                             JsonMapper jsonMapper,
                             @Value("${app.public-base-url}") String publicBaseUrl) {
        this.sharedLinkRepository = sharedLinkRepository;
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.tripService = tripService;
        this.budgetRecalculator = budgetRecalculator;
        this.jsonMapper = jsonMapper;
        this.publicBaseUrl = publicBaseUrl;
    }

    @Transactional
    public ShareLinkResponse create(Long userId, Long tripId, Integer expiresInDays) {
        tripService.requireOwner(userId, tripId);

        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);

        SharedLink link = new SharedLink();
        link.setTripId(tripId);
        link.setToken(HexFormat.of().formatHex(bytes));
        link.setPermission("VIEW");
        link.setCreatedBy(userId);
        if (expiresInDays != null) {
            link.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusDays(expiresInDays));
        }
        SharedLink saved = sharedLinkRepository.saveAndFlush(link);

        String base = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
        return new ShareLinkResponse(
                saved.getId(),
                saved.getToken(),
                base + "/share/" + saved.getToken(),
                saved.getPermission(),
                saved.getExpiresAt() == null ? null : saved.getExpiresAt().toInstant(ZoneOffset.UTC));
    }

    @Transactional
    public void revoke(Long userId, Long tripId, Long linkId) {
        tripService.requireOwner(userId, tripId);
        SharedLink link = sharedLinkRepository.findByIdAndTripId(linkId, tripId)
                .orElseThrow(() -> new NotFoundException("Ссылка не найдена"));
        sharedLinkRepository.delete(link);
    }

    @Transactional
    public GuestTripResponse guestView(String token) {
        SharedLink link = sharedLinkRepository.findByToken(token)
                .filter(l -> l.getExpiresAt() == null
                        || l.getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC)))
                .orElseThrow(() -> new NotFoundException(LINK_NOT_FOUND));
        Trip trip = tripRepository.findById(link.getTripId())
                .orElseThrow(() -> new NotFoundException(LINK_NOT_FOUND));

        List<DayPlan> days = dayPlanRepository.findByTripIdOrderByDayNumber(trip.getId());
        Map<Long, List<RoutePoint>> pointsByDay = days.isEmpty()
                ? Map.of()
                : routePointRepository
                .findByDayPlanIdInOrderByOrderIndex(days.stream().map(DayPlan::getId).toList())
                .stream().collect(Collectors.groupingBy(RoutePoint::getDayPlanId));

        List<GuestTripResponse.GuestDay> guestDays = days.stream()
                .map(day -> new GuestTripResponse.GuestDay(
                        day.getDayNumber(), day.getDate(), day.getTitle(), day.getSummary(),
                        pointsByDay.getOrDefault(day.getId(), List.of()).stream()
                                .map(point -> new GuestTripResponse.GuestPoint(
                                        point.getType().name(), point.getName(), point.getDescription(),
                                        point.getAddress(), point.getLatitude(), point.getLongitude(),
                                        point.getStartTime(), point.getEndTime(), point.getDurationMinutes(),
                                        BudgetMath.groupPrice(trip,point,ru.shturmanai.entity.BudgetArticleKind.VISIT), point.getOrderIndex()))
                                .toList()))
                .toList();

        BudgetSnapshot budget = budgetRecalculator.recalculate(trip.getId(), false);
        Map<String, BigDecimal> byCategory = jsonMapper.readValue(
                jsonMapper.readTree(budget.getDetails()).path("plannedByCategory").toString(), new TypeReference<Map<String, BigDecimal>>() {
                });

        return new GuestTripResponse(
                trip.getTitle(),
                trip.getCity(),
                trip.getStartDate(),
                trip.getEndDate(),
                trip.getPeopleCount(),
                trip.getInterests(),
                trip.getStatus().name(),
                guestDays,
                new GuestTripResponse.GuestBudget(
                        budget.getTotalBudget(), budget.getPlannedExpenses(), budget.getRemaining(),
                        budget.getRemaining().signum() < 0, byCategory));
    }
}