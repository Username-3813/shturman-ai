package ru.shturmanai.controller;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.dto.response.GenerateJobResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.catalog.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class PublicationActionsController {
    private final PublicationTemplateService templates;
    private final PublicationReportService reports;

    public PublicationActionsController(PublicationTemplateService templates,PublicationReportService reports) {
        this.templates=templates;this.reports=reports;
    }

    @PostMapping("/public-routes/{id}/copy")
    public ResponseEntity<PublicationTemplateService.CopyResult> copy(@AuthenticationPrincipal AuthUser auth,
            @PathVariable UUID id,@RequestHeader(value="Idempotency-Key",required=false) String key,
            @Valid @RequestBody PublicationTemplateService.CopyRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(templates.copy(auth.id(),id,request,key));
    }
    @GetMapping("/trips/{tripId}/publication-template")
    public ResponseEntity<PublicationTemplateService.Template> template(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId) {
        return noStore(templates.template(auth.id(),tripId));
    }
    @PostMapping("/trips/{tripId}/publication-template/adapt")
    public ResponseEntity<GenerateJobResponse> adapt(@AuthenticationPrincipal AuthUser auth,@PathVariable Long tripId,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody PublicationTemplateService.AdaptRequest request) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(templates.adapt(auth.id(),tripId,request,key));
    }
    @PostMapping("/public-routes/{id}/reports")
    public ResponseEntity<PublicationReportService.Report> report(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id,
            @Valid @RequestBody PublicationReportService.Request request) {
        return noStore(reports.submit(auth.id(),id,request));
    }
    @GetMapping("/public-routes/{id}/my-report")
    public ResponseEntity<PublicationReportService.Report> myReport(@AuthenticationPrincipal AuthUser auth,@PathVariable UUID id) {
        return noStore(reports.own(auth.id(),id));
    }

    private static <T> ResponseEntity<T> noStore(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
