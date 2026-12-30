package ru.shturmanai.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.entity.BudgetArticleKind;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.BookingService;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/bookings")
public class BookingController {
    private final BookingService bookings;
    public BookingController(BookingService bookings) { this.bookings = bookings; }

    @GetMapping
    public ResponseEntity<BookingService.Result> get(@AuthenticationPrincipal AuthUser actor, @PathVariable Long tripId) {
        return response(bookings.get(actor.id(), tripId));
    }

    @PutMapping("/points/{pointId}/{article}")
    public ResponseEntity<BookingService.Result> point(@AuthenticationPrincipal AuthUser actor, @PathVariable Long tripId,
            @PathVariable Long pointId, @PathVariable BudgetArticleKind article, @RequestBody BookingService.Update update) {
        return response(bookings.savePoint(actor.id(), tripId, pointId, article, update));
    }

    @PutMapping("/logistics")
    public ResponseEntity<BookingService.Result> logistics(@AuthenticationPrincipal AuthUser actor, @PathVariable Long tripId,
            @RequestBody BookingService.LogisticsUpdate update) {
        return response(bookings.saveLogistics(actor.id(), tripId, update));
    }

    private ResponseEntity<BookingService.Result> response(BookingService.Result value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
