package ru.shturmanai.controller;

import ru.shturmanai.dto.response.DayResponse;
import ru.shturmanai.entity.DayWeather;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.integration.weather.WeatherClient;
import ru.shturmanai.integration.weather.WeatherForecast;
import ru.shturmanai.repository.DayWeatherRepository;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.TripService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Weather", description = "Прогноз погоды по поездке")
public class WeatherController {

    private final TripService tripService;
    private final DayWeatherRepository dayWeatherRepository;
    private final WeatherClient weatherClient;

    public WeatherController(TripService tripService,
                             DayWeatherRepository dayWeatherRepository,
                             WeatherClient weatherClient) {
        this.tripService = tripService;
        this.dayWeatherRepository = dayWeatherRepository;
        this.weatherClient = weatherClient;
    }

    @GetMapping("/trips/{tripId}/weather")
    @Operation(summary = "Погода по поездке",
            description = "Возвращает актуальный прогноз. Если недоступен (даты в прошлом или дальше 16 дней) — сохранённый снимок из БД.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Прогноз погоды"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<List<DayResponse.WeatherResponse>> getWeather(
            @AuthenticationPrincipal AuthUser authUser, @PathVariable Long tripId) {
        Trip trip = tripService.getOwned(authUser.id(), tripId);

        WeatherForecast forecast = null;
        try {
            forecast = weatherClient.getForecast(trip.getCityLatitude(), trip.getCityLongitude(),
                    trip.getStartDate(), trip.getEndDate());
        } catch (Exception ignored) {}

        if (forecast != null && forecast.days() != null && !forecast.days().isEmpty()) {
            return ResponseEntity.ok(forecast.days().stream().map(this::toResponse).toList());
        }

        Map<java.time.LocalDate, DayWeather> saved = dayWeatherRepository.findByTripIdOrderByDate(tripId).stream()
                .collect(Collectors.toMap(DayWeather::getDate, w -> w, (a, b) -> a));
        return ResponseEntity.ok(saved.values().stream()
                .sorted((a, b) -> a.getDate().compareTo(b.getDate()))
                .map(this::toResponse).toList());
    }

    private DayResponse.WeatherResponse toResponse(WeatherForecast.DayForecast day) {
        return new DayResponse.WeatherResponse(day.date(), day.temperatureMin(), day.temperatureMax(),
                day.precipitationMm(), day.precipitationProb(), day.windSpeedMax(),
                day.weatherCode(), day.description(), "LIVE");
    }

    private DayResponse.WeatherResponse toResponse(DayWeather e) {
        return new DayResponse.WeatherResponse(e.getDate(), e.getTemperatureMin(), e.getTemperatureMax(),
                e.getPrecipitationMm(), e.getPrecipitationProb(), e.getWindSpeedMax(),
                e.getWeatherCode(), e.getDescription(), e.getSource());
    }
}
