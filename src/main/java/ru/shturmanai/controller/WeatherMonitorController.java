package ru.shturmanai.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.response.WeatherMonitorResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.WeatherMonitorStore;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/weather-monitor")
public class WeatherMonitorController {
    private final WeatherMonitorStore store;
    public WeatherMonitorController(WeatherMonitorStore store) { this.store=store; }

    @GetMapping
    public WeatherMonitorResponse find(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId) {
        return store.find(auth.id(),tripId);
    }

    @PostMapping("/notifications/{notificationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,@PathVariable UUID notificationId) {
        store.read(auth.id(),tripId,notificationId);
    }
}
