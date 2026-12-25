package ru.shturmanai.controller;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.request.UpdateGroupInterestsRequest;
import ru.shturmanai.dto.response.GroupInterestsResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.GroupInterestService;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/group-interests")
public class GroupInterestsController {
    private final GroupInterestService service;
    public GroupInterestsController(GroupInterestService service) { this.service=service; }

    @GetMapping
    public ResponseEntity<GroupInterestsResponse> get(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(auth.id(),tripId));
    }
    @PutMapping
    public ResponseEntity<GroupInterestsResponse> save(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @Valid @RequestBody UpdateGroupInterestsRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.save(auth.id(),tripId,request));
    }
    @DeleteMapping
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @RequestParam(required=false) UUID expectedRevision) {
        service.delete(auth.id(),tripId,expectedRevision);
        return ResponseEntity.noContent().build();
    }
}
