package ru.shturmanai.controller;

import ru.shturmanai.dto.request.AddPlaceRequest;
import ru.shturmanai.dto.response.PlaceResponse;
import ru.shturmanai.dto.response.PointPhotosResponse;
import ru.shturmanai.service.CatalogPointWriter;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.PlaceSearchService;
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

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Places", description = "Поиск мест 2ГИС, фото точек маршрута и добавление мест в день")
public class PlaceController {

    private final PlaceSearchService placeSearchService;

    public PlaceController(PlaceSearchService placeSearchService) {
        this.placeSearchService = placeSearchService;
    }

    @GetMapping("/trips/{tripId}/places")
    @Operation(summary = "Поиск мест 2ГИС вокруг города поездки",
            description = "Показывает название, адрес, рейтинг, рубрики и фото. Кеш 30 минут.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Список мест (может быть пустым)"),
            @ApiResponse(responseCode = "400", description = "Запрос короче 2 или длиннее 120 символов"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
            @ApiResponse(responseCode = "429", description = "Слишком много поисковых запросов"),
            @ApiResponse(responseCode = "503", description = "Поиск мест временно недоступен")
    })
    public ResponseEntity<List<PlaceResponse>> search(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @RequestParam("q") String query) {
        return ResponseEntity.ok(placeSearchService.search(authUser.id(), tripId, query));
    }

    @PostMapping("/trips/{tripId}/days/{dayId}/places")
    @Operation(summary = "Добавить место из поиска в день маршрута",
            description = "Вставляет подтверждённое посещение в свободный интервал, проверяя версию, часы, логистику, дороги и бюджет. Цена неизвестна до подтверждения.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Точка создана"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные места"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка или день не найдены"),
            @ApiResponse(responseCode = "409", description = "Конфликт версии, расписания или защищённой дороги"),
            @ApiResponse(responseCode = "422", description = "Маршрут не редактируется в статусе поездки")
    })
    public ResponseEntity<CatalogPointWriter.InsertResponse> addPlace(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long dayId,
            @Valid @RequestBody AddPlaceRequest request) {
        var created = placeSearchService.addPlaceToDay(authUser.id(), tripId, dayId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/trips/{tripId}/points/{pointId}/photos")
    @Operation(summary = "Фотографии точки маршрута",
            description = "Ищет место в 2ГИС по адресу точки (или названию) и возвращает фото.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Список фото (может быть пустым)"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка или точка не найдены"),
            @ApiResponse(responseCode = "503", description = "Поиск мест временно недоступен")
    })
    public ResponseEntity<PointPhotosResponse> photos(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long pointId) {
        return ResponseEntity.ok(placeSearchService.photos(authUser.id(), tripId, pointId));
    }
}
