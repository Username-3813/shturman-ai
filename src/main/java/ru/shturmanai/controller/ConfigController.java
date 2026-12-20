package ru.shturmanai.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Config", description = "Публичная конфигурация для фронтенда")
public class ConfigController {

    private final String mapApiKey;
    private final String publicBaseUrl;

    public ConfigController(@Value("${app.geocoder.dgis-api-key:}") String mapApiKey,
                            @Value("${app.public-base-url:http://localhost:8080}") String publicBaseUrl) {
        this.mapApiKey = mapApiKey == null ? "" : mapApiKey.trim();
        this.publicBaseUrl = publicBaseUrl;
    }

    @GetMapping("/config")
    @Operation(summary = "Публичная конфигурация приложения",
            description = "Возвращает ключ API 2ГИС (MapGL) для фронтенда. Эндпоинт публичный.")
    public ResponseEntity<Map<String, Object>> config() {
        return ResponseEntity.ok(Map.of(
                "mapApiKey", mapApiKey,
                "publicBaseUrl", publicBaseUrl));
    }
}
