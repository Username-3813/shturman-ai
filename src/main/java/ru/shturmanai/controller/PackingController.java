package ru.shturmanai.controller;

import ru.shturmanai.dto.request.GeneratePackingListRequest;
import ru.shturmanai.dto.request.SavePackingItemRequest;
import ru.shturmanai.dto.response.PackingListResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.PackingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trips/{tripId}/packing")
@Tag(name = "Packing", description = "Чек-лист вещей поездки с AI-генерацией")
public class PackingController {

    private final PackingService packingService;

    public PackingController(PackingService packingService) {
        this.packingService = packingService;
    }

    @GetMapping
    @Operation(summary = "Чек-лист вещей поездки")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Список вещей"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<PackingListResponse> list(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.ok(packingService.list(authUser.id(), tripId));
    }

    @PostMapping
    @Operation(summary = "Добавить пункт в чек-лист")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Пункт добавлен"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
            @ApiResponse(responseCode = "409", description = "Статус поездки не разрешает изменения")
    })
    public ResponseEntity<PackingListResponse.ItemResponse> add(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @RequestBody SavePackingItemRequest request) {
        return ResponseEntity.ok(packingService.add(authUser.id(), tripId, request));
    }

    @PostMapping("/generate")
    @Operation(summary = "Сгенерировать чек-лист нейросетью",
            description = "AI составит список вещей по городу, датам, погоде и составу группы. Текущий список заменяется.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Чек-лист составлен"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
            @ApiResponse(responseCode = "409", description = "Статус поездки не разрешает изменения"),
            @ApiResponse(responseCode = "503", description = "Нейросеть недоступна")
    })
    public ResponseEntity<PackingListResponse> generate(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @RequestBody(required = false) GeneratePackingListRequest request) {
        return ResponseEntity.ok(packingService.generate(authUser.id(), tripId, request));
    }

    @PatchMapping("/{itemId}")
    @Operation(summary = "Изменить пункт чек-листа (например, отметить «взял»)")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Пункт обновлён"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка или пункт не найдены"),
            @ApiResponse(responseCode = "409", description = "Статус поездки не разрешает изменения")
    })
    public ResponseEntity<PackingListResponse.ItemResponse> update(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long itemId,
            @RequestBody SavePackingItemRequest request) {
        return ResponseEntity.ok(packingService.update(authUser.id(), tripId, itemId, request));
    }

    @DeleteMapping("/{itemId}")
    @Operation(summary = "Удалить пункт чек-листа")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Пункт удалён"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка или пункт не найдены"),
            @ApiResponse(responseCode = "409", description = "Статус поездки не разрешает изменения")
    })
    public ResponseEntity<Void> delete(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId,
            @PathVariable Long itemId) {
        packingService.delete(authUser.id(), tripId, itemId);
        return ResponseEntity.noContent().build();
    }
}
