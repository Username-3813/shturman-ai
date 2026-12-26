package ru.shturmanai.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.CacheControl;
import ru.shturmanai.exception.BadRequestException;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.shturmanai.dto.response.PageResponse;
import ru.shturmanai.entity.AiGenerationJob;
import ru.shturmanai.entity.AiJobStatus;
import ru.shturmanai.entity.AppSetting;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.repository.AiGenerationJobRepository;
import ru.shturmanai.repository.AuditEventRepository;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.OpsService;
import ru.shturmanai.service.SwitchService;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Панель OPS (ТЗ 5.0, 6.6, НФТ-007/008, КА-042): аварийные выключатели,
 * версионированные настройки, аудит и статистика задач. Доступ только
 * с роли OPS/ADMIN, с allowlist IP и обязательным TOTP (OpsAccessFilter).
 * Все действия журналируются.
 */
@RestController
@RequestMapping("/api/v1/ops")
@Tag(name = "OPS", description = "Служебная панель управления (6.6)")
public class OpsController {

    private final OpsService opsService;
    private final SwitchService switchService;
    private final AiGenerationJobRepository jobRepository;
    private final AuditEventRepository auditRepository;

    public OpsController(OpsService opsService,
                         SwitchService switchService,
                         AiGenerationJobRepository jobRepository,
                         AuditEventRepository auditRepository) {
        this.opsService = opsService;
        this.switchService = switchService;
        this.jobRepository = jobRepository;
        this.auditRepository = auditRepository;
    }

    // ------------------------------------------------------------------
    // Аварийные выключатели
    // ------------------------------------------------------------------

    @GetMapping("/switches")
    @Operation(summary = "Состояние аварийных выключателей",
            description = "Аварийная блокировка действует немедленно (не дольше 1 секунды)")
    public ResponseEntity<List<Map<String, Object>>> switches() {
        return noStore(opsService.allSwitches());
    }

    @PutMapping("/switches/{service}")
    @Operation(summary = "Переключить сервис",
            description = "Аварийное отключение AI, PLACES, GEOCODER, WEATHER, GENERATION, EXPORT_PDF. "
                    + "Новые платные вызовы останавливаются сразу (НФТ-049, КА-042)")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Выключатель переключён")
    })
    public ResponseEntity<Map<String, Object>> setSwitch(
            @AuthenticationPrincipal AuthUser authUser,
            @PathVariable String service,
            @Valid @RequestBody SwitchRequest request) {
        ServiceSwitch.Service parsed;
        try {parsed=ServiceSwitch.Service.valueOf(service.trim().toUpperCase(java.util.Locale.ROOT));}
        catch(IllegalArgumentException ex) {throw new BadRequestException("Неизвестный сервис");}
        ServiceSwitch updated = opsService.setSwitch(authUser.id(),parsed,request.enabled(),request.reason(),request.expectedVersion());
        return noStore(Map.of(
                "service", updated.getService().name(),
                "enabled", updated.isEnabled(),
                "version", updated.getVersion(),
                "reason", updated.getReason() == null ? "" : updated.getReason(),
                "updatedAt", updated.getUpdatedAt().toInstant(ZoneOffset.UTC).toString()));
    }

    // ------------------------------------------------------------------
    // Версионированные настройки
    // ------------------------------------------------------------------

    @GetMapping("/settings")
    @Operation(summary = "Настройки приложения", description = "Настройки хранятся с версиями (ТЗ 5.0)")
    public ResponseEntity<List<Map<String, Object>>> settings() {
        return noStore(opsService.allSettings());
    }

    @PutMapping("/settings/{key}")
    @Operation(summary = "Изменить настройку",
            description = "Каждая правка увеличивает версию и попадает в историю; действует без пересборки")
    public ResponseEntity<Map<String, Object>> setSetting(
            @AuthenticationPrincipal AuthUser authUser,
            @PathVariable String key,
            @Valid @RequestBody SettingRequest request) {
        AppSetting updated = opsService.setSetting(authUser.id(),key,request.value(),request.reason(),request.expectedVersion());
        return settingResult(updated);
    }

    @GetMapping("/settings/catalog")
    public ResponseEntity<List<Map<String,Object>>> settingCatalog() {return noStore(opsService.settingCatalog());}

    @PutMapping("/settings/{key}/rollback")
    public ResponseEntity<Map<String,Object>> rollback(@AuthenticationPrincipal AuthUser authUser,
            @PathVariable String key,@Valid @RequestBody RollbackRequest request) {
        return settingResult(opsService.rollback(authUser.id(),key,request.targetVersion(),request.reason(),request.expectedVersion()));
    }

    private static ResponseEntity<Map<String,Object>> settingResult(AppSetting updated) {
        return noStore(Map.of(
                "key", updated.getKey(),
                "value", updated.getValue(),
                "version", updated.getVersion(),
                "updatedAt", updated.getUpdatedAt().toInstant(ZoneOffset.UTC).toString()));
    }

    @GetMapping("/settings/{key}/history")
    @Operation(summary = "История настройки", description = "Правки имеют автора, время, версию и механизм отката")
    public ResponseEntity<List<Map<String, Object>>> settingHistory(@PathVariable String key) {
        return noStore(opsService.settingHistory(key));
    }

    // ------------------------------------------------------------------
    // Аудит и статистика
    // ------------------------------------------------------------------

    @GetMapping("/audit")
    @Operation(summary = "Журнал аудита",
            description = "Действия OPS и системные события; без паролей, токенов и лишних ПДн (КА-022)")
    public ResponseEntity<PageResponse<AuditEntryResponse>> audit(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Page<AuditEvent> events = auditRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(
                Math.min(1000,Math.max(0,page)), Math.min(200,Math.max(1,size)), Sort.by("createdAt","id").descending()));
        return noStore(PageResponse.from(events, AuditEntryResponse::from));
    }

    @GetMapping("/stats")
    @Operation(summary = "Статистика задач и переключателей",
            description = "Задачи генерации по статусам, режимы подбора и состояние сервисов")
    public ResponseEntity<Map<String, Object>> stats() {
        Map<String, Long> byStatus = new java.util.LinkedHashMap<>();
        for (AiJobStatus status : AiJobStatus.values()) {
            byStatus.put(status.name(), jobRepository.countByStatus(status));
        }
        return noStore(Map.of(
                "jobsByStatus", byStatus,
                "switches", opsService.allSwitches()));
    }

    public record SwitchRequest(@NotNull Boolean enabled,@NotBlank @Size(max=500) String reason,
                                @NotNull @Min(0) Long expectedVersion) {}
    public record SettingRequest(@NotBlank @Size(max=500) String value,@NotBlank @Size(max=500) String reason,
                                 @NotNull @Min(0) Long expectedVersion) {}
    public record RollbackRequest(@NotNull @Min(1) Long targetVersion,@NotBlank @Size(max=500) String reason,
                                  @NotNull @Min(1) Long expectedVersion) {}
    private static <T> ResponseEntity<T> noStore(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    public record AuditEntryResponse(
            Long id,
            Long actorId,
            String actorType,
            String eventType,
            String entityType,
            String entityId,
            String correlationId,
            Instant createdAt
    ) {
        public static AuditEntryResponse from(AuditEvent event) {
            return new AuditEntryResponse(
                    event.getId(),
                    event.getActorId(),
                    event.getActorType().name(),
                    event.getEventType(),
                    event.getEntityType(),
                    event.getEntityId(),
                    event.getCorrelationId(),
                    event.getCreatedAt().toInstant(ZoneOffset.UTC));
        }
    }
}
