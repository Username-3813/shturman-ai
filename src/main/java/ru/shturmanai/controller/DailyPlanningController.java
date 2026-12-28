package ru.shturmanai.controller;

import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.DailyPlanningService;
import java.util.List;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/daily-planning")
public class DailyPlanningController {
    private final DailyPlanningService service;
    public DailyPlanningController(DailyPlanningService service) {this.service=service;}
    @GetMapping
    public ResponseEntity<DailyPlanningService.Result> get(@AuthenticationPrincipal AuthUser actor,@PathVariable Long tripId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(actor.id(),tripId));
    }
    @PutMapping
    public ResponseEntity<DailyPlanningService.Result> save(@AuthenticationPrincipal AuthUser actor,@PathVariable Long tripId,
            @RequestBody DailyPlanningService.Update update) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.save(actor.id(),tripId,update));
    }
    @GetMapping("/agenda")
    public ResponseEntity<List<DailyPlanningService.PublicDay>> agenda(@AuthenticationPrincipal AuthUser actor,@PathVariable Long tripId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.agenda(actor.id(),tripId));
    }
}
