package ru.shturmanai.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.core.env.Environment;
import ru.shturmanai.config.ExternalIntegrations;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Публичная конфигурация для фронтенда (ТЗ 5.0, КА-041, 22.1).
 * Разделение ключей: наружу выдаётся только клиентский ключ карты MapGL
 * (DGIS_MAP_API_KEY, ограниченный доменом в кабинете поставщика). Серверные
 * ключи Places/Геокодера (DGIS_API_KEY) наружу не передаются никогда.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Config", description = "Публичная конфигурация для фронтенда")
public class ConfigController {

    private final String mapApiKey;
    private final String publicBaseUrl;

    public ConfigController(@Value("${app.map.key:}") String mapApiKey,
                            @Value("${app.public-base-url:http://localhost:8080}") String publicBaseUrl,
                            @Value("${app.map.provider-limit-confirmed:false}") boolean limitConfirmed,
                            @Value("${app.geocoder.dgis-api-key:}") String serverKey, Environment environment) {
        String candidate = mapApiKey == null ? "" : mapApiKey.trim();
        this.mapApiKey = ExternalIntegrations.liveAllowed(environment) && limitConfirmed && !candidate.equals(serverKey.trim()) ? candidate : "";
        this.publicBaseUrl = publicBaseUrl;
    }

    @GetMapping("/config")
    @Operation(summary = "Публичная конфигурация приложения",
            description = "Возвращает клиентский ключ карты MapGL (DGIS_MAP_API_KEY, ограниченный доменом) "
                    + "и адрес сервиса. Серверные ключи 2ГИС и AI наружу не передаются (КА-041)")
    public ResponseEntity<Map<String, Object>> config() {
        return ResponseEntity.ok(Map.of(
                "mapApiKey", mapApiKey,
                "publicBaseUrl", publicBaseUrl));
    }
}
