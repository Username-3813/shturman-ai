package ru.shturmanai.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.TripLogisticsService;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/logistics")
public class TripLogisticsController {
    private final TripLogisticsService service;
    public TripLogisticsController(TripLogisticsService service) { this.service=service; }

    @GetMapping
    public ResponseEntity<TripLogisticsService.Result> get(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(auth.id(),tripId));
    }

    @PutMapping
    public ResponseEntity<TripLogisticsService.Result> save(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @RequestBody TripLogisticsService.Update update) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.save(auth.id(),tripId,update));
    }
}
