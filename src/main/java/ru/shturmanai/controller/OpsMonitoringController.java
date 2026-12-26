package ru.shturmanai.controller;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.service.OpsOverviewService;

@RestController
@RequestMapping("/api/v1/ops")
public class OpsMonitoringController {
    private final OpsOverviewService overview;
    public OpsMonitoringController(OpsOverviewService overview) {this.overview=overview;}

    @GetMapping("/overview")
    public ResponseEntity<OpsOverviewService.Overview> overview(@RequestParam(defaultValue="7") int days) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview.overview(days));
    }
}
