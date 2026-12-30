package ru.shturmanai.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.ManualScheduleService;

@RestController
@RequestMapping("/api/v1/trips/{tripId}")
public class ManualScheduleController {
    private final ManualScheduleService service;
    public ManualScheduleController(ManualScheduleService service) {this.service=service;}

    @PatchMapping("/days/{dayId}/schedule")
    public ManualScheduleService.Result schedule(@AuthenticationPrincipal AuthUser actor,@PathVariable Long tripId,
            @PathVariable Long dayId,@RequestBody ManualScheduleService.Update update) {
        return service.schedule(actor.id(),tripId,dayId,update);
    }

    @PutMapping("/schedule/order")
    public ManualScheduleService.ReorderResult reorder(@AuthenticationPrincipal AuthUser actor,@PathVariable Long tripId,
            @RequestBody ManualScheduleService.ReorderUpdate update) {
        return service.reorder(actor.id(),tripId,update);
    }

    @PutMapping("/rest-days")
    public ManualScheduleService.RestResult rest(@AuthenticationPrincipal AuthUser actor,@PathVariable Long tripId,
            @RequestBody ManualScheduleService.RestUpdate update) {
        return service.rest(actor.id(),tripId,update);
    }
}
