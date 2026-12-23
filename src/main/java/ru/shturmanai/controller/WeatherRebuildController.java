package ru.shturmanai.controller;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.request.WeatherRebuildRequest;
import ru.shturmanai.dto.response.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.WeatherRebuildService;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/weather-rebuild")
public class WeatherRebuildController {
    private final WeatherRebuildService service;
    public WeatherRebuildController(WeatherRebuildService service) { this.service=service; }

    @GetMapping("/preview")
    public WeatherRebuildPreviewResponse find(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId) {
        return service.find(auth.id(),tripId);
    }

    @PostMapping("/preview")
    public WeatherRebuildPreviewResponse preview(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @Valid @RequestBody WeatherRebuildRequest request,
            @RequestHeader(value="Idempotency-Key",required=false) String key) {
        return service.preview(auth.id(),tripId,request,key);
    }

    @PostMapping("/{previewId}/confirm")
    public ResponseEntity<GenerateJobResponse> confirm(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @PathVariable UUID previewId,@Valid @RequestBody WeatherRebuildRequest request,
            @RequestHeader(value="Idempotency-Key",required=false) String key) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.confirm(auth.id(),tripId,previewId,request,key));
    }
}
