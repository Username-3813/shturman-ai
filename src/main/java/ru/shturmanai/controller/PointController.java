package ru.shturmanai.controller;

import ru.shturmanai.dto.request.UpdateTransportRequest;
import ru.shturmanai.dto.response.PointResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.RoutePointService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Route points", description = "Редактирование точек маршрута и дороги между ними")
public class PointController {

    private final RoutePointService routePointService;

    private final ru.shturmanai.service.CatalogPointService catalogPoints;
    private final ru.shturmanai.service.CatalogPointWriter catalogWriter;

    public PointController(RoutePointService routePointService, ru.shturmanai.service.CatalogPointService catalogPoints,
                           ru.shturmanai.service.CatalogPointWriter catalogWriter) {
        this.routePointService = routePointService;
        this.catalogPoints = catalogPoints;
        this.catalogWriter = catalogWriter;
    }

    @PatchMapping("/trips/{tripId}/points/{pointId}/flags")
    @Operation(summary = "Отметить обязательное или посещённое подтверждённое место")
    public PointResponse updateFlags(@AuthenticationPrincipal AuthUser user,
            @PathVariable Long tripId, @PathVariable Long pointId,
            @Valid @RequestBody ru.shturmanai.dto.request.UpdatePointFlagsRequest request) {
        return catalogWriter.updateFlags(user.id(), tripId, pointId, request);
    }

    @PatchMapping("/trips/{tripId}/points/{pointId}/place")
    @Operation(summary = "Заменить одну точку объектом из 2ГИС без перестроения дня")
    public PointResponse replacePlace(@AuthenticationPrincipal AuthUser user,
            @PathVariable Long tripId, @PathVariable Long pointId,
            @Valid @RequestBody ru.shturmanai.dto.request.ReplacePointRequest request) {
        return catalogPoints.replace(user.id(), tripId, pointId, request);
    }

    @PatchMapping("/trips/{tripId}/points/{pointId}/transport")
    @Operation(summary = "Обновить дорогу от предыдущей точки",
            description = "Меняет вид транспорта, время в пути, стоимость и подсказку. " +
                    "mode = null убирает участок дороги. Бюджет пересчитывается автоматически.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Обновлённая точка"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные (время, стоимость, длина подсказки)"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "403", description = "Статус поездки не позволяет редактировать маршрут"),
            @ApiResponse(responseCode = "404", description = "Поездка или точка не найдены")
    })
    public ResponseEntity<PointResponse> updateTransport(
            @AuthenticationPrincipal AuthUser authUser,
            @Parameter(description = "Идентификатор поездки") @PathVariable Long tripId,
            @Parameter(description = "Идентификатор точки маршрута") @PathVariable Long pointId,
            @Valid @RequestBody UpdateTransportRequest request) {
        return ResponseEntity.ok(routePointService.updateTransport(authUser.id(), tripId, pointId, request));
    }
}
