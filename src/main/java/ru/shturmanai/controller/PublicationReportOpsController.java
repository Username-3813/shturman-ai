package ru.shturmanai.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.catalog.PublicRoute;
import ru.shturmanai.service.catalog.PublicationReportService;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ops/route-publication-reports")
public class PublicationReportOpsController {
    private final PublicationReportService reports;
    public PublicationReportOpsController(PublicationReportService reports) {this.reports=reports;}

    @GetMapping
    public ResponseEntity<PublicRoute.Page<PublicationReportService.Report>> list(@AuthenticationPrincipal AuthUser auth,
            @RequestParam(defaultValue="OPEN") PublicationReportService.ReportStatus status,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return noStore(reports.list(auth.id(),status,page,size));
    }
    public record Resolution(@NotNull PublicationReportService.Decision decision) {}
    @PutMapping("/{id}/decision")
    public ResponseEntity<PublicationReportService.Report> decide(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id,
            @Valid @RequestBody Resolution request) {
        return noStore(reports.decide(auth.id(),id,request.decision()));
    }
    private static <T> ResponseEntity<T> noStore(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
