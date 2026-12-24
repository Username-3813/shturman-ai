package ru.shturmanai.controller;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.request.UpdateTravelerProfileRequest;
import ru.shturmanai.dto.response.TravelerProfileResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.TravelerProfileService;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users/me/traveler-profile")
public class TravelerProfileController {
    private final TravelerProfileService service;
    public TravelerProfileController(TravelerProfileService service) { this.service=service; }

    @GetMapping
    public ResponseEntity<TravelerProfileResponse> get(@AuthenticationPrincipal AuthUser auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(auth.id()));
    }

    @PutMapping
    public ResponseEntity<TravelerProfileResponse> save(@AuthenticationPrincipal AuthUser auth,
            @Valid @RequestBody UpdateTravelerProfileRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.save(auth.id(),request));
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthUser auth,
            @RequestParam(required=false) UUID expectedRevision) {
        service.delete(auth.id(),expectedRevision);
        return ResponseEntity.noContent().build();
    }
}
