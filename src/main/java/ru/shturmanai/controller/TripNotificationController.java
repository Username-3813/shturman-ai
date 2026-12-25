package ru.shturmanai.controller;

import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.response.TripRouteNotification;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.TripNotificationService;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class TripNotificationController {
    private final TripNotificationService service;
    public TripNotificationController(TripNotificationService service) { this.service=service; }

    @GetMapping("/trip-notifications")
    public ResponseEntity<List<TripRouteNotification>> inbox(@AuthenticationPrincipal AuthUser auth,
            @RequestParam(defaultValue="false") boolean unreadOnly,@RequestParam(defaultValue="50") int limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.inbox(auth.id(),unreadOnly,limit));
    }

    @PostMapping("/trips/{tripId}/notifications/{eventId}/read")
    public ResponseEntity<Void> read(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,@PathVariable UUID eventId) {
        service.read(auth.id(),tripId,eventId);
        return ResponseEntity.noContent().build();
    }
}
