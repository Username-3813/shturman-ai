package ru.shturmanai.controller;

import ru.shturmanai.dto.response.ExportResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.CalendarExportService;
import ru.shturmanai.service.ExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Export", description = "Экспорт маршрута в PDF и календарь (.ics)")
public class ExportController {

    private final ExportService exportService;
    private final CalendarExportService calendarExportService;

    public ExportController(ExportService exportService, CalendarExportService calendarExportService) {
        this.exportService = exportService;
        this.calendarExportService = calendarExportService;
    }

    @PostMapping("/trips/{tripId}/exports/pdf")
    @Operation(summary = "Запуск экспорта в PDF",
            description = "Создает задачу и сразу отвечает 202. Статус опрашивай через GET /exports/{exportId}")
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Экспорт запущен"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена"),
            @ApiResponse(responseCode = "503", description = "Сервис экспорта перегружен")
    })
    public ResponseEntity<ExportResponse> start(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ExportResponse.from(exportService.startPdf(authUser.id(), tripId)));
    }

    @GetMapping("/exports/{exportId}")
    @Operation(summary = "Состояние экспорта", description = "Доступно только владельцу поездки")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Состояние экспорта"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Экспорт не найден")
    })
    public ResponseEntity<ExportResponse> get(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long exportId) {
        return ResponseEntity.ok(ExportResponse.from(exportService.get(authUser.id(), exportId)));
    }

    @GetMapping("/exports/{exportId}/download")
    @Operation(summary = "Скачивание PDF", description = "Только владелец. Файл должен быть в статусе READY")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "PDF-файл"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Экспорт или файл не найдены"),
            @ApiResponse(responseCode = "409", description = "Файл еще формируется"),
            @ApiResponse(responseCode = "422", description = "Экспорт завершился ошибкой")
    })
    public ResponseEntity<Resource> download(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long exportId) {
        ExportService.DownloadFile file = exportService.download(authUser.id(), exportId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .body(new FileSystemResource(file.path()));
    }

    @GetMapping("/trips/{tripId}/calendar.ics")
    @Operation(summary = "Экспорт маршрута в календарь (.ics)",
            description = "iCalendar 2.0 (RFC 5545): каждый день — событие на весь день, точки с временем — отдельные события в UTC. Открывается в Google Calendar, Яндекс Календаре, Apple Calendar и Outlook.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "iCalendar-файл"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен токен"),
            @ApiResponse(responseCode = "404", description = "Поездка не найдена")
    })
    public ResponseEntity<String> calendar(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
            @PathVariable Long tripId) {
        CalendarExportService.IcsFile file = calendarExportService.buildForTrip(authUser.id(), tripId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8"))
                // имя файла может быть кириллицей — отдаём по RFC 5987 (filename*=UTF-8''...)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(file.content());
    }
}