package ru.shturmanai.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.response.WeatherMonitorResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.WeatherMonitorStore;

import java.util.List;

@RestController
@RequestMapping("/api/v1/weather-notifications")
public class WeatherNotificationController {
    private final WeatherMonitorStore store;
    public WeatherNotificationController(WeatherMonitorStore store) { this.store=store; }

    @GetMapping
    public List<WeatherMonitorResponse.InboxItem> inbox(@AuthenticationPrincipal AuthUser auth,
            @RequestParam(defaultValue="false") boolean unreadOnly,@RequestParam(defaultValue="50") int limit) {
        return store.inbox(auth.id(),unreadOnly,limit);
    }
}
