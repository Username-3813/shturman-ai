package ru.shturmanai.controller;

import ru.shturmanai.dto.response.DayResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.DayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/days")
@Tag(name = "Days", description = "Дни маршрута (только просмотр, маршрут составляет AI)")
public class DayController {

    private final DayService dayService;

    public DayController(DayService dayService) {
        this.dayService = dayService;
    }

    @GetMapping
    @Operation(summary = "Список дней поездки", description = "Дни отсортированы по номеру. Маршрут составляет AI, ручное редактирование недоступно.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Список дней"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<List<DayResponse>> list(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(dayService.list(authUser.id(), tripId));
    }

    @GetMapping("/{dayId}")
    @Operation(summary = "Просмотр дня")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "День"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка или день не найдены")
    })
    public ResponseEntity<DayResponse> get(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long dayId) {
        return ResponseEntity.ok(dayService.get(authUser.id(), tripId, dayId));
    }
}
