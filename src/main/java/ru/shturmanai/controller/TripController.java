package ru.shturmanai.controller;

import ru.shturmanai.dto.request.CreateTripRequest;
import ru.shturmanai.dto.response.PageResponse;
import ru.shturmanai.dto.response.TripResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.TripService;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.shturmanai.dto.request.UpdateTripRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;

@RestController
@RequestMapping("/api/v1/trips")
@Tag(name = "Trips", description = "Поездки пользователя")
public class TripController {

    private final TripService tripService;
    private final ru.shturmanai.service.TripAccessService tripAccessService;

    private final ru.shturmanai.service.auth.AccountRiskService risks;

    public TripController(TripService tripService,
                          ru.shturmanai.service.TripAccessService tripAccessService, ru.shturmanai.service.auth.AccountRiskService risks) {
        this.tripService = tripService;
        this.tripAccessService = tripAccessService;
        this.risks = risks;
    }

    private TripResponse withRole(Long userId, ru.shturmanai.entity.Trip trip) {
        return TripResponse.from(trip, tripAccessService.roleOf(trip.getId(), userId));
    }

    @PostMapping
    @Operation(summary = "Создание поездки",
            description = "Проверяет город через геокодер, сохраняет координаты и таймзону. Статус новой поездки: DRAFT")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Поездка создана"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "422", description = "Город не найден"),
            @ApiResponse(responseCode = "503", description = "Геокодер недоступен")
    })
    public ResponseEntity<TripResponse> create(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @Valid @RequestBody CreateTripRequest request) {
        risks.requireEligible(authUser.id());
        TripResponse response = TripResponse.from(tripService.create(authUser.id(), request));
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    @Operation(summary = "Список моих поездок", description = "Постраничный список поездок текущего пользователя")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Страница поездок"),
            @ApiResponse(responseCode = "400", description = "Некорректные параметры страницы или сортировки"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен")
    })
    public ResponseEntity<PageResponse<TripResponse>> list(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @Parameter(description = "Номер страницы, начиная с 0") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Размер страницы, от 1 до 100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "Сортировка: поле,направление. Поля: createdAt, startDate, title",
                    example = "createdAt,desc")
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        return ResponseEntity.ok(PageResponse.from(
                tripService.list(authUser.id(), page, size, sort),
                t -> TripResponse.from(t, t.getOwnerId().equals(authUser.id())
                        ? ru.shturmanai.entity.TripMemberRole.OWNER : ru.shturmanai.entity.TripMemberRole.PARTICIPANT)));
    }

    @GetMapping("/{tripId}")
    @Operation(summary = "Просмотр поездки")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Поездка"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<TripResponse> get(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(withRole(authUser.id(), tripService.getOwned(authUser.id(), tripId)));
    }

    @PatchMapping("/{tripId}")
        @Operation(summary = "Изменение поездки",
                description = "Меняет поля и статус поездки. Обязательно указывай version из последнего ответа. "
                        + "Если версия устарела, вернется 409")
        @ApiResponses({
                @ApiResponse(responseCode = "200", description = "Поездка обновлена"),
                @ApiResponse(responseCode = "400", description = "Некорректные данные"),
                @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
                @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
                @ApiResponse(responseCode = "409", description = "Версия устарела"),
                @ApiResponse(responseCode = "422", description = "Город не найден или недопустимый переход статуса"),
                @ApiResponse(responseCode = "503", description = "Геокодер недоступен")
        })
        public ResponseEntity<TripResponse> update(
                @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
                @PathVariable Long tripId,
                @Valid @RequestBody UpdateTripRequest request) {
        return ResponseEntity.ok(withRole(authUser.id(), tripService.update(authUser.id(), tripId, request)));
        }

        @PostMapping("/{tripId}/archive")
        @Operation(summary = "Архивация поездки",
                description = "Переводит завершенную или отмененную поездку в статус ARCHIVED")
        @ApiResponses({
                @ApiResponse(responseCode = "200", description = "Поездка в архиве"),
                @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
                @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
                @ApiResponse(responseCode = "422", description = "Из текущего статуса архивация недоступна")
        })
        public ResponseEntity<TripResponse> archive(
                @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
                @PathVariable Long tripId) {
        return ResponseEntity.ok(TripResponse.from(tripService.archive(authUser.id(), tripId)));
        }

        @DeleteMapping("/{tripId}")
        @Operation(summary = "Удаление поездки",
                description = "Удаляет поездку навсегда вместе со всеми связанными данными")
        @ApiResponses({
                @ApiResponse(responseCode = "204", description = "Поездка удалена"),
                @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
                @ApiResponse(responseCode = "404", description = "Поездка не найдена")
        })
        public ResponseEntity<Void> delete(
                @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
                @PathVariable Long tripId) {
        tripService.delete(authUser.id(), tripId);
        return ResponseEntity.noContent().build();
        }
}