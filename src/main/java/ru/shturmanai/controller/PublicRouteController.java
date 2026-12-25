package ru.shturmanai.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.ai.Pace;
import ru.shturmanai.ai.TravelerPreferences.Category;
import ru.shturmanai.dto.request.PublishRouteRequest;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.catalog.PublicRouteService;
import java.math.BigDecimal;
import java.util.UUID;
import static ru.shturmanai.service.catalog.PublicRoute.*;

@RestController
@RequestMapping("/api/v1")
public class PublicRouteController {
    private final PublicRouteService service;
    public PublicRouteController(PublicRouteService service) {this.service=service;}

    @PostMapping("/trips/{tripId}/publication")
    public ResponseEntity<Submission> submit(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @Valid @RequestBody PublishRouteRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(service.submit(auth.id(),tripId,request));
    }
    @GetMapping("/trips/{tripId}/publication")
    public ResponseEntity<Submission> own(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId) {
        return noStore(service.own(auth.id(),tripId));
    }
    @DeleteMapping("/trips/{tripId}/publication/{id}")
    public ResponseEntity<Void> withdraw(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,@PathVariable UUID id) {
        service.withdraw(auth.id(),tripId,id);return ResponseEntity.noContent().build();
    }
    @GetMapping("/public-routes")
    public ResponseEntity<Page<Card>> list(@AuthenticationPrincipal AuthUser auth,
            @RequestParam(required=false) String q,@RequestParam(required=false) String city,
            @RequestParam(required=false) Integer minDays,@RequestParam(required=false) Integer maxDays,
            @RequestParam(required=false) BigDecimal maxBudget,@RequestParam(required=false) Category category,
            @RequestParam(required=false) Pace pace,@RequestParam(required=false) Season season,
            @RequestParam(required=false) GroupKind groupKind,@RequestParam(required=false) Boolean familySuitable,
            @RequestParam(required=false) BigDecimal minRating,@RequestParam(defaultValue="NEWEST") Sort sort,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return noStore(service.list(auth==null?null:auth.id(),new Query(q,city,minDays,maxDays,maxBudget,category,pace,
                season,groupKind,familySuitable,minRating,sort,page,size),false));
    }
    @GetMapping("/users/me/favorite-routes")
    public ResponseEntity<Page<Card>> favorites(@AuthenticationPrincipal AuthUser auth,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return noStore(service.list(auth.id(),new Query(null,null,null,null,null,null,null,null,null,null,null,Sort.NEWEST,page,size),true));
    }
    @GetMapping("/public-routes/{id}")
    public ResponseEntity<Detail> detail(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id) {
        return noStore(service.detail(auth==null?null:auth.id(),id));
    }
    @PutMapping("/public-routes/{id}/favorite")
    public ResponseEntity<Void> favorite(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id) {
        service.favorite(auth.id(),id);return ResponseEntity.noContent().build();
    }
    @DeleteMapping("/public-routes/{id}/favorite")
    public ResponseEntity<Void> unfavorite(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id) {
        service.unfavorite(auth.id(),id);return ResponseEntity.noContent().build();
    }
    public record Rating(@NotNull @Min(1) @Max(5) Integer score) {}
    @PutMapping("/public-routes/{id}/rating")
    public ResponseEntity<Card> rate(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id,@Valid @RequestBody Rating rating) {
        return noStore(service.rate(auth.id(),id,rating.score()));
    }
    private static <T> ResponseEntity<T> noStore(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
