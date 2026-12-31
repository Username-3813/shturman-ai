package ru.shturmanai.controller;

import ru.shturmanai.dto.request.GenerateItineraryRequest;
import ru.shturmanai.dto.response.GenerateJobResponse;
import ru.shturmanai.dto.response.ItineraryResponse;
import ru.shturmanai.dto.response.JobResponse;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.AiJobService;
import ru.shturmanai.service.ItineraryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Itinerary", description = "Генерация маршрута и состояние задач")
public class ItineraryController {

    private final ItineraryService itineraryService;
    private final AiJobService aiJobService;

    public ItineraryController(ItineraryService itineraryService, AiJobService aiJobService) {
        this.itineraryService = itineraryService;
        this.aiJobService = aiJobService;
    }

    @PostMapping("/trips/{tripId}/itinerary/generate")
    @Operation(summary = "Запуск генерации маршрута",
            description = "Создает задачу и сразу отвечает 202. Состояние задачи опрашивай через GET /itinerary/jobs/{jobId}")
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Задача создана"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
            @ApiResponse(responseCode = "409", description = "Генерация уже идет или маршрут существует, а regenerate не указан"),
            @ApiResponse(responseCode = "422", description = "Маршрут не редактируется в статусе поездки"),
            @ApiResponse(responseCode = "503", description = "Сервис генерации перегружен")
    })
    public ResponseEntity<GenerateJobResponse> generate(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @Parameter(description = "Ключ идемпотентности (UUID), обязателен (НФТ-017): повтор возвращает ту же задачу без списания квоты")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody(required = false) GenerateItineraryRequest request) {
        GenerateJobResponse job = itineraryService.startGeneration(authUser.id(), tripId, request, idempotencyKey);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    @PostMapping("/trips/{tripId}/itinerary/rebuild")
    @Operation(summary = "Частичное перестроение выбранных дней",
            description = "Сохраняет защищённые точки и исходные интервалы; требует версию маршрута и ключ идемпотентности")
    public ResponseEntity<GenerateJobResponse> rebuild(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ru.shturmanai.dto.request.PartialRebuildRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(itineraryService.startPartialRebuild(authUser.id(), tripId, request, idempotencyKey));
    }

    @GetMapping("/trips/{tripId}/itinerary/jobs/latest")
    @Operation(summary = "Последняя задача поездки", description = "Только владелец, без вызовов провайдера; 204, если задач ещё нет")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "Последняя задача"),
            @ApiResponse(responseCode = "204", description = "Задач ещё нет"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")})
    public ResponseEntity<JobResponse> latestJob(@Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
                                                  @PathVariable Long tripId) {
        return aiJobService.latestOwned(authUser.id(), tripId)
                .map(job -> ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                        .body(JobResponse.from(job, aiJobService.warningsOf(job))))
                .orElseGet(() -> ResponseEntity.noContent().cacheControl(org.springframework.http.CacheControl.noStore()).build());
    }

    @GetMapping("/itinerary/jobs/{jobId}")
    @Operation(summary = "Состояние задачи генерации",
            description = "Доступно только владельцу поездки. Чужая задача возвращает 404")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Состояние задачи"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Задача не найдена")
    })
    public ResponseEntity<JobResponse> getJob(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long jobId) {
        AiGenerationJob job = aiJobService.getOwned(authUser.id(), jobId);
        return ResponseEntity.ok(JobResponse.from(job, aiJobService.warningsOf(job)));
    }

    @GetMapping("/trips/{tripId}/itinerary")
@Operation(summary = "Маршрут поездки",
        description = "Дни с точками, статус поездки и предупреждения последней успешной генерации")
@ApiResponses({
        @ApiResponse(responseCode = "200", description = "Маршрут"),
        @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
        @ApiResponse(responseCode = "404", description = "Поездка не найдена")
})
public ResponseEntity<ItineraryResponse> getItinerary(
        @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
        @PathVariable Long tripId) {
    return ResponseEntity.ok(itineraryService.getItinerary(authUser.id(), tripId));
}
}