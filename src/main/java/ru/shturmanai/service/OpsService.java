package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import ru.shturmanai.service.provider.ProviderBudgetLock;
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

    public OpsService(ServiceSwitchRepository switchRepository,
                      AppSettingRepository settingRepository,
                      AppSettingHistoryRepository historyRepository,
                      AuditService auditService, ProviderBudgetLock budgetLock) {
        this.switchRepository = switchRepository;
        this.settingRepository = settingRepository;
        this.historyRepository = historyRepository;
        this.auditService = auditService;
        this.budgetLock = budgetLock;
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
