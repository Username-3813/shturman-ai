package ru.shturmanai.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
@Tag(name = "Health", description = "Проверка состояния сервиса")
public class HealthController {

    private final JdbcTemplate jdbcTemplate;
    private final String applicationName;

    public HealthController(JdbcTemplate jdbcTemplate,
                            @Value("${spring.application.name}") String applicationName) {
        this.jdbcTemplate = jdbcTemplate;
        this.applicationName = applicationName;
    }

    /** Liveness: не проверяет БД и внешние API. */
    @GetMapping("/live")
    public ResponseEntity<Map<String,String>> live() {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of("status","ok"));
    }

    @GetMapping("/ping")
    @Operation(
            summary = "Проверка работы сервиса",
            description = "Выполняет запрос SELECT 1 к базе данных. Возвращает 200, если база отвечает, и 503, если нет."
    )
    public ResponseEntity<Map<String, String>> ping() {
        try {
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of(
                    "status", "ok",
                    "application", applicationName,
                    "database", "up"));
        } catch (Exception e) {
            return ResponseEntity.status(503).cacheControl(org.springframework.http.CacheControl.noStore()).body(Map.of(
                    "status", "error",
                    "application", applicationName,
                    "database", "down"));
        }
    }
}