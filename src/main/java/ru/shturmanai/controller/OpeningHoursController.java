package ru.shturmanai.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.OpeningHoursRefreshService;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/opening-hours")
public class OpeningHoursController {
    private final OpeningHoursRefreshService refresh;
    public OpeningHoursController(OpeningHoursRefreshService refresh){this.refresh=refresh;}
    @GetMapping
    public OpeningHoursRefreshService.Proposal proposal(@io.swagger.v3.oas.annotations.Parameter(hidden=true) @AuthenticationPrincipal AuthUser user,@PathVariable Long tripId){
        return refresh.proposal(user.id(),tripId);
    }
    @PostMapping("/refresh")
    public OpeningHoursRefreshService.Result refresh(@io.swagger.v3.oas.annotations.Parameter(hidden=true) @AuthenticationPrincipal AuthUser user,@PathVariable Long tripId,
                                                      @RequestBody OpeningHoursRefreshService.Request request){
        return refresh.refresh(user.id(),tripId,request);
    }
}
