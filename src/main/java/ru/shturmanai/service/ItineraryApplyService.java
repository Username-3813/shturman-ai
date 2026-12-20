package ru.shturmanai.service;

import ru.shturmanai.ai.AiResponseException;
import ru.shturmanai.ai.AiRouteValidator;
import ru.shturmanai.ai.RouteGenerationRequest;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.DayPlan;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.PointSource;
import ru.shturmanai.entity.RoutePoint;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.integration.geocoding.GeocodingClient;
import ru.shturmanai.integration.geocoding.GeocodeResult;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.DayPlanRepository;
import ru.shturmanai.repository.DayWeatherRepository;
import ru.shturmanai.repository.RoutePointRepository;
import ru.shturmanai.repository.TripRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
public class ItineraryApplyService {

    private static final Logger log = LoggerFactory.getLogger(ItineraryApplyService.class);
    private static final int MAX_MESSAGE_LENGTH = 2000;

    private final AiGenerationJobRepository jobRepository;
    private final TripRepository tripRepository;
    private final DayPlanRepository dayPlanRepository;
    private final RoutePointRepository routePointRepository;
    private final DayWeatherRepository dayWeatherRepository;
    private final AiRouteValidator validator;
    private final BudgetRecalculator budgetRecalculator;
    private final GeocodingClient geocodingClient;
    private final JsonMapper jsonMapper;

    public ItineraryApplyService(AiGenerationJobRepository jobRepository,
                                TripRepository tripRepository,
                                DayPlanRepository dayPlanRepository,
                                RoutePointRepository routePointRepository,
                                DayWeatherRepository dayWeatherRepository,
                                AiRouteValidator validator,
                                BudgetRecalculator budgetRecalculator,
                                GeocodingClient geocodingClient,
                                JsonMapper jsonMapper) {
        this.jobRepository = jobRepository;
        this.tripRepository = tripRepository;
        this.dayPlanRepository = dayPlanRepository;
        this.routePointRepository = routePointRepository;
        this.dayWeatherRepository = dayWeatherRepository;
        this.validator = validator;
        this.budgetRecalculator = budgetRecalculator;
        this.geocodingClient = geocodingClient;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public void apply(Long jobId, String rawResponse) {
        AiGenerationJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null || job.getStatus() != AiJobStatus.RUNNING) return;
        Trip trip = tripRepository.findByIdForUpdate(job.getTripId()).orElse(null);
        if (trip == null) return;

        job.setResponsePayload(rawResponse);
        RouteGenerationRequest request = jsonMapper.readValue(job.getRequestPayload(), RouteGenerationRequest.class);

        if (!trip.getStatus().isRouteEditable()) { fail(job, trip, "Статус поездки изменился, маршрут не сохранен"); return; }
        if (!request.startDate().equals(trip.getStartDate()) || !request.endDate().equals(trip.getEndDate())
                || !request.city().equals(trip.getCity())) {
            fail(job, trip, "Даты или город поездки изменились во время генерации, маршрут не сохранен"); return;
        }
        if (!request.regenerate() && dayPlanRepository.existsByTripId(trip.getId())) {
            fail(job, trip, "Маршрут был изменен во время генерации, результат не сохранен"); return;
        }

        AiRouteValidator.ValidatedRoute route;
        try { route = validator.validate(rawResponse, request); }
        catch (AiResponseException e) { fail(job, trip, e.getMessage()); return; }

        dayPlanRepository.deleteAllForTrip(trip.getId());
        dayWeatherRepository.deleteAllForTrip(trip.getId());
        saveWeatherSnapshot(trip.getId(), request.weather());

        for (AiRouteValidator.ValidDay validDay : route.days()) {
            DayPlan day = new DayPlan();
            day.setTripId(trip.getId());
            day.setDate(validDay.date());
            day.setDayNumber((int) ChronoUnit.DAYS.between(trip.getStartDate(), validDay.date()) + 1);
            day.setTitle(validDay.title());
            day.setSummary(validDay.summary());
            DayPlan savedDay = dayPlanRepository.save(day);

            List<RoutePoint> points = new ArrayList<>();
            int orderIndex = 1;
            for (AiRouteValidator.ValidPoint validPoint : validDay.points()) {
                RoutePoint point = new RoutePoint();
                point.setDayPlanId(savedDay.getId());
                point.setType(validPoint.type());
                point.setName(validPoint.name());
                point.setDescription(validPoint.description());
                point.setAddress(validPoint.address());
                // Геокодируем адрес через Яндекс — заменяем координаты AI на реальные
                BigDecimal[] realCoords = geocodePoint(validPoint, request.city());
                if (realCoords != null) {
                    point.setLatitude(realCoords[0]);
                    point.setLongitude(realCoords[1]);
                } else {
                    point.setLatitude(validPoint.latitude());
                    point.setLongitude(validPoint.longitude());
                }
                point.setStartTime(validPoint.start());
                point.setEndTime(validPoint.end());
                point.setDurationMinutes(validPoint.durationMinutes());
                point.setCostEstimate(validPoint.cost());
                if (validPoint.transportFromPrevious() != null) {
                    point.setTransportMode(validPoint.transportFromPrevious().mode());
                    point.setTransportMinutes(validPoint.transportFromPrevious().minutes());
                    point.setTransportCost(validPoint.transportFromPrevious().cost());
                    point.setTransportNote(validPoint.transportFromPrevious().note());
                }
                point.setOrderIndex(orderIndex++);
                point.setSource(PointSource.AI);
                point.setConfidence(validPoint.confidence());
                points.add(point);
            }
            routePointRepository.saveAll(points);
        }
        budgetRecalculator.recalculate(trip.getId(), false);
        boolean partial = !route.problems().isEmpty();
        job.setStatus(partial ? AiJobStatus.PARTIAL : AiJobStatus.SUCCEEDED);
        job.setWarnings(jsonMapper.writeValueAsString(route.warnings()));
        job.setErrorMessage(partial ? truncate(String.join("; ", route.problems())) : null);
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));

        if (trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.READY);
    }

    /**
     * Геокодирует адрес точки через Яндекс Геокодер.
     * Возвращает [latitude, longitude] или null, если адрес не найден.
     */
    private BigDecimal[] geocodePoint(AiRouteValidator.ValidPoint point, String city) {
        String address = point.address();
        if (address == null || address.isBlank()) {
            return null;
        }
        try {
            String fullAddress = address.contains(city) ? address : city + ", " + address;
            GeocodeResult result = geocodingClient.geocodeAddress(fullAddress);
            return new BigDecimal[]{result.latitude(), result.longitude()};
        } catch (Exception e) {
            log.warn("Не удалось геокодировать адрес '{}': {}", address, e.getMessage());
            return null;
        }
    }

    private void saveWeatherSnapshot(Long tripId, WeatherForecast weather) {
        if (weather == null || weather.days() == null || weather.days().isEmpty()) return;
        List<DayWeather> records = new ArrayList<>();
        for (WeatherForecast.DayForecast day : weather.days()) {
            DayWeather entity = new DayWeather();
            entity.setTripId(tripId);
            entity.setDate(day.date());
            entity.setTemperatureMin(day.temperatureMin());
            entity.setTemperatureMax(day.temperatureMax());
            entity.setPrecipitationMm(day.precipitationMm());
            entity.setPrecipitationProb(day.precipitationProb());
            entity.setWindSpeedMax(day.windSpeedMax());
            entity.setWeatherCode(day.weatherCode());
            entity.setDescription(day.description());
            entity.setSource(weather.city() == null ? "UNKNOWN" : weather.city().toUpperCase(Locale.ROOT));
            records.add(entity);
        }
        dayWeatherRepository.saveAll(records);
    }

    private void fail(AiGenerationJob job, Trip trip, String message) {
        job.setStatus(AiJobStatus.FAILED);
        job.setErrorMessage(truncate(message));
        job.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
        if (trip.getStatus() == TripStatus.PLANNING) trip.setStatus(TripStatus.DRAFT);
    }

    private String truncate(String message) {
        return message.length() > MAX_MESSAGE_LENGTH ? message.substring(0, MAX_MESSAGE_LENGTH) : message;
    }
}