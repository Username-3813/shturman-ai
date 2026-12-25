package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import ru.shturmanai.service.provider.ProviderBudgetLock;
import ru.shturmanai.service.auth.AuthSecurityLock;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.service.provider.ProviderBudgetPolicy;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.AppSetting;
import ru.shturmanai.entity.AppSettingHistory;
import ru.shturmanai.entity.AuditEvent;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.repository.AppSettingHistoryRepository;
import ru.shturmanai.repository.AppSettingRepository;
import ru.shturmanai.repository.ServiceSwitchRepository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Служебные операции OPS (ТЗ 5.0, 6.6): аварийные выключатели с немедленным
 * действием и версионированные настройки с историей (журнал изменений).
 * Все действия записываются в аудит (НФТ-008) и не содержат секретов.
 */
@Service
public class OpsService {

    private final ServiceSwitchRepository switchRepository;
    private final AppSettingRepository settingRepository;
    private final AppSettingHistoryRepository historyRepository;
    private final AuditService auditService;
    private final ProviderBudgetLock budgetLock;
    private final AuthSecurityLock authLock;

    public OpsService(ServiceSwitchRepository switchRepository,
                      AppSettingRepository settingRepository,
                      AppSettingHistoryRepository historyRepository,
                      AuditService auditService, ProviderBudgetLock budgetLock, AuthSecurityLock authLock) {
        this.switchRepository = switchRepository;
        this.settingRepository = settingRepository;
        this.historyRepository = historyRepository;
        this.auditService = auditService;
        this.budgetLock = budgetLock;
        this.authLock = authLock;
    }

    // ------------------------------------------------------------------
    // Выключатели
    // ------------------------------------------------------------------

    public List<Map<String, Object>> allSwitches() {
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (ServiceSwitch.Service service : ServiceSwitch.Service.values()) {
            ServiceSwitch sw = switchRepository.findById(service).orElse(null);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("service", service.name());
            row.put("label", service.label());
            row.put("enabled", sw == null ? true : sw.isEnabled());
            row.put("version", sw == null ? 1 : sw.getVersion());
            row.put("reason", sw == null ? "" : sw.getReason());
            row.put("updatedAt", sw == null ? null
                    : sw.getUpdatedAt().toInstant(ZoneOffset.UTC).toString());
            result.add(row);
        }
        return result;
    }

    /** Переключает сервис: блокировка действует немедленно (SwitchService кеш 1 с). */
    @Transactional
    public ServiceSwitch setSwitch(Long operatorId, ServiceSwitch.Service service,
                                   boolean enabled, String reason) {
        budgetLock.acquire();
        if (service == ServiceSwitch.Service.REGISTRATION) {
            if (reason == null || reason.isBlank() || reason.length() > 500) throw new BadRequestException("Укажи причину изменения регистрации");
            authLock.acquire();
        }
        ServiceSwitch sw = switchRepository.findById(service).orElseGet(() -> {
            ServiceSwitch fresh = new ServiceSwitch();
            fresh.setService(service);
            return fresh;
        });
        sw.setEnabled(enabled);
        sw.setVersion(sw.getVersion() + 1);
        sw.setUpdatedBy(operatorId);
        sw.setReason(truncate(reason, 500));
        ServiceSwitch saved = switchRepository.save(sw);

        auditService.record(operatorId, AuditEvent.ActorType.OPS, "SERVICE_SWITCH_CHANGED",
                "SERVICE", service.name(),
                Map.of("enabled", enabled, "version", saved.getVersion(),
                        "reason", saved.getReason() == null ? "" : saved.getReason()));
        return saved;
    }

    // ------------------------------------------------------------------
    // Настройки с версиями
    // ------------------------------------------------------------------

    public List<Map<String, Object>> allSettings() {
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (AppSetting setting : settingRepository.findAll()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", setting.getKey());
            row.put("value", setting.getValue());
            row.put("valueType", setting.getValueType().name());
            row.put("version", setting.getVersion());
            row.put("updatedAt", setting.getUpdatedAt().toInstant(ZoneOffset.UTC).toString());
            result.add(row);
        }
        return result;
    }

    /** Записывает настройку: версия +1, история сохраняется (12.13 Plan/PolicyVersion). */
    @Transactional
    public AppSetting setSetting(Long operatorId, String key, String value, String reason) {
        if (key.startsWith(ProviderBudgetPolicy.PREFIX)) {
            ProviderBudgetPolicy.validateSetting(key, value, reason);
            budgetLock.acquire();
        }
        if (key.startsWith("app.auth.") || key.startsWith("app.rate-limit.")) {
            if (!key.matches("app\\.auth\\.(captcha|mail)\\.(day|month)-limit")
                    && !key.equals("app.auth.new-account-requests-before-check")
                    && !key.matches("app\\.rate-limit\\.(login-per-minute|register-per-minute|register-per-hour|refresh-per-minute|mail-per-address-hour|mail-per-ip-hour|places-per-minute)")) {
                throw new BadRequestException("Неизвестный параметр защиты регистрации");
            }
            try {
                int n = Integer.parseInt(value.trim());
                if (n <= 0 || n > (key.equals("app.auth.new-account-requests-before-check") ? 10000 : 1000000)
                        || reason == null || reason.isBlank() || reason.length() > 500) throw new NumberFormatException();
            } catch (RuntimeException e) { throw new BadRequestException("Укажи допустимый положительный лимит и причину"); }
            budgetLock.acquire();
            authLock.acquire();
        }
        if (key.startsWith("app.weather.monitor-")) {
            WeatherMonitorPolicy.validateSetting(key,value,reason);
            budgetLock.acquire();
        }
        if (key.equals("app.catalog.publication-enabled")) {
            if(value==null || !(value.equals("true") || value.equals("false")) || reason==null || reason.isBlank() || reason.length()>500)
                throw new BadRequestException("Укажи true/false и основание изменения доступности публичного каталога");
        }
        if (key.equals("app.quotas.full-generation-per-day") || key.equals("app.quotas.full-generation-attempts-per-day")
                || key.equals("app.quotas.publication-per-month") || key.equals("app.quotas.publication-submissions-per-day") || key.equals("app.quotas.publication-reports-per-day")) {
            try {
                int n = Integer.parseInt(value.trim());
                if (n <= 0 || n > 10000 || reason == null || reason.isBlank() || reason.length() > 500)
                    throw new NumberFormatException();
            } catch (RuntimeException e) { throw new BadRequestException("Укажи допустимый положительный лимит и причину"); }
        }
        AppSetting setting = settingRepository.findByKey(key).orElseGet(() -> {
            AppSetting fresh = new AppSetting();
            fresh.setKey(key);
            fresh.setValueType(guessType(value));
            fresh.setVersion(0);
            return fresh;
        });
        String oldValue = setting.getValue();
        setting.setValue(value);
        setting.setValueType(guessType(value));
        setting.setVersion(setting.getVersion() + 1);
        setting.setUpdatedBy(operatorId);
        setting.setReason(truncate(reason, 500));
        AppSetting saved = settingRepository.save(setting);

        AppSettingHistory history = new AppSettingHistory();
        history.setKey(key);
        history.setOldValue(oldValue);
        history.setNewValue(value);
        history.setVersion(saved.getVersion());
        history.setChangedBy(operatorId);
        history.setReason(truncate(reason, 500));
        historyRepository.save(history);

        auditService.record(operatorId, AuditEvent.ActorType.OPS, "SETTING_CHANGED",
                "SETTING", key,
                Map.of("version", saved.getVersion()));
        return saved;
    }

    public List<Map<String, Object>> settingHistory(String key) {
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (AppSettingHistory row : historyRepository.findByKeyOrderByChangedAtDesc(key)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", row.getKey());
            item.put("oldValue", row.getOldValue());
            item.put("newValue", row.getNewValue());
            item.put("version", row.getVersion());
            item.put("changedBy", row.getChangedBy());
            item.put("changedAt", row.getChangedAt().toInstant(ZoneOffset.UTC).toString());
            item.put("reason", row.getReason());
            result.add(item);
        }
        return result;
    }

    private AppSetting.ValueType guessType(String value) {
        if (value == null) return AppSetting.ValueType.STRING;
        String v = value.trim();
        if (v.equalsIgnoreCase("true") || v.equalsIgnoreCase("false")) return AppSetting.ValueType.BOOL;
        if (v.matches("-?\\d+")) return AppSetting.ValueType.INT;
        if (v.matches("-?\\d+\\.\\d+")) return AppSetting.ValueType.DECIMAL;
        return AppSetting.ValueType.STRING;
    }

    private String truncate(String value, int limit) {
        if (value == null) return null;
        return value.length() > limit ? value.substring(0, limit) : value;
    }
}
