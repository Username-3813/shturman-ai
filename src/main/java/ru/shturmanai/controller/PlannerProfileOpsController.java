package ru.shturmanai.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.ai.PlannerProfile;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.PlannerProfileService;

import java.util.List;

@RestController
@RequestMapping("/api/v1/ops/planner-profile")
public class PlannerProfileOpsController {
    private final PlannerProfileService profiles;

    public PlannerProfileOpsController(PlannerProfileService profiles) {this.profiles=profiles;}

    @GetMapping
    public ResponseEntity<PlannerProfileService.Revision> current() {return noStore(profiles.latest());}

    @GetMapping("/history")
    public ResponseEntity<List<PlannerProfileService.Revision>> history() {return noStore(profiles.history());}

    @GetMapping("/history/{version}")
    public ResponseEntity<PlannerProfileService.Revision> revision(@PathVariable long version) {
        return noStore(profiles.revision(version));
    }

    @PutMapping
    public ResponseEntity<PlannerProfileService.Revision> change(@AuthenticationPrincipal AuthUser actor,
            @Valid @RequestBody Change request) {
        return noStore(profiles.change(actor.id(),request.expectedVersion(),request.parameters(),request.reason()));
    }

    @PutMapping("/rollback")
    public ResponseEntity<PlannerProfileService.Revision> rollback(@AuthenticationPrincipal AuthUser actor,
            @Valid @RequestBody Rollback request) {
        return noStore(profiles.rollback(actor.id(),request.expectedVersion(),request.targetVersion(),request.reason()));
    }

    public record Change(@NotNull @Min(1) Long expectedVersion,@NotNull PlannerProfile.Parameters parameters,
                         @NotBlank @Size(max=500) String reason) {}
    public record Rollback(@NotNull @Min(1) Long expectedVersion,@NotNull @Min(1) Long targetVersion,
                           @NotBlank @Size(max=500) String reason) {}
    private static <T> ResponseEntity<T> noStore(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
