package ru.shturmanai.controller;

import ru.shturmanai.dto.response.WeatherAdviceResponse;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.WeatherAdviceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/weather-advice")
@Tag(name = "WeatherAdvice", description = "Советы нейросети: как погода повлияет на план поездки")
public class WeatherAdviceController {

    private final WeatherAdviceService weatherAdviceService;

    public WeatherAdviceController(WeatherAdviceService weatherAdviceService) {
        this.weatherAdviceService = weatherAdviceService;
    }

    @GetMapping
    @Operation(summary = "Последний совет по погоде",
            description = "Возвращает сохранённый совет. Если совет ещё не запрашивался — 404.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Совет найден"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена или совет ещё не запрашивался")
    })
    public ResponseEntity<WeatherAdviceResponse> find(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        WeatherAdviceResponse advice = weatherAdviceService.find(authUser.id(), tripId);
        if (advice == null) throw new NotFoundException("Совет ещё не запрашивался. Сгенерируй его");
        return ResponseEntity.ok(advice);
    }

    @PostMapping
    @Operation(summary = "Сгенерировать совет по погоде заново",
            description = "AI оценивает план поездки против прогноза погоды и подсказывает, что заменить или перенести.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Совет готов"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
            @ApiResponse(responseCode = "409", description = "Прогноз погоды недоступен"),
            @ApiResponse(responseCode = "503", description = "Нейросеть недоступна")
    })
    public ResponseEntity<WeatherAdviceResponse> generate(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(weatherAdviceService.generate(authUser.id(), tripId));
    }
}
