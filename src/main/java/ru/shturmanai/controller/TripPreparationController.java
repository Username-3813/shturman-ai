package ru.shturmanai.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.TripPreparationService;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trip-preparations")
public class TripPreparationController {
    private final TripPreparationService service;
    public TripPreparationController(TripPreparationService service) {this.service=service;}

    @PostMapping
    public ResponseEntity<TripPreparationService.View> start(@AuthenticationPrincipal AuthUser auth) {
        return noStore(service.start(auth.id()));
    }
    @GetMapping("/{id}")
    public ResponseEntity<TripPreparationService.View> get(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id) {
        return noStore(service.get(auth.id(),id));
    }
    @PostMapping("/{id}/turns")
    public ResponseEntity<TripPreparationService.View> turn(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id,
              @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody TripPreparationService.TurnRequest request) {
        return noStore(service.turn(auth.id(),id,request,key));
    }
    @PostMapping("/{id}/confirm")
    public ResponseEntity<TripPreparationService.CreatedTrip> confirm(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id,
              @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody TripPreparationService.ConfirmRequest request) {
        return noStore(service.confirm(auth.id(),id,request,key));
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<TripPreparationService.View> cancel(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id,
                                                               @RequestParam long expectedVersion) {
        return noStore(service.cancel(auth.id(),id,expectedVersion));
    }
    private <T> ResponseEntity<T> noStore(T value) {return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
}
