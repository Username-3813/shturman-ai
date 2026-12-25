package ru.shturmanai.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.catalog.PublicRouteService;
import java.util.UUID;
import static ru.shturmanai.service.catalog.PublicRoute.*;

@RestController
@RequestMapping("/api/v1/ops/route-publications")
public class PublicRouteOpsController {
    private final PublicRouteService service;
    public PublicRouteOpsController(PublicRouteService service) {this.service=service;}
    @GetMapping
    public ResponseEntity<Page<Submission>> list(@RequestParam(defaultValue="PENDING") Status status,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return noStore(service.reviewList(status,page,size));
    }
    @GetMapping("/{id}")
    public ResponseEntity<Submission> get(@PathVariable UUID id) {return noStore(service.review(id));}
    public record Decision(@NotNull Action action,Reason reason) {}
    @PutMapping("/{id}/decision")
    public ResponseEntity<Submission> decide(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id,
            @Valid @RequestBody Decision request) {return noStore(service.decide(auth.id(),id,request.action(),request.reason()));}
    private static <T> ResponseEntity<T> noStore(T result) {return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);}
}
