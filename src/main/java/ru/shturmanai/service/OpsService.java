package ru.shturmanai.service;

import org.springframework.stereotype.Service;
import ru.shturmanai.service.provider.ProviderBudgetLock;
import ru.shturmanai.service.auth.AuthSecurityLock;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import org.springframework.core.env.Environment;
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
    private final Environment environment;

    public OpsService(ServiceSwitchRepository switchRepository,
                      AppSettingRepository settingRepository,
                      AppSettingHistoryRepository historyRepository,
                      AuditService auditService, ProviderBudgetLock budgetLock, AuthSecurityLock authLock, Environment environment) {
        this.switchRepository = switchRepository;
        this.settingRepository = settingRepository;
        this.historyRepository = historyRepository;
        this.auditService = auditService;
        this.budgetLock = budgetLock;
        this.authLock = authLock;
        this.environment = environment;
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
            row.put("enabled", sw != null && sw.isEnabled());
            row.put("version", sw == null ? 0 : sw.getVersion());
            row.put("present", sw != null);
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
                                   boolean enabled, String reason, Long expectedVersion) {
        reason=OpsSettingPolicy.reason(reason);
        budgetLock.acquire();
        if (service == ServiceSwitch.Service.REGISTRATION) {
            authLock.acquire();
        }
        ServiceSwitch sw = switchRepository.findById(service).orElseGet(() -> {
            ServiceSwitch fresh = new ServiceSwitch();
            fresh.setService(service);fresh.setVersion(0);
            return fresh;
        });
        requireVersion(expectedVersion,sw.getVersion());
        sw.setEnabled(enabled);
        sw.setVersion(sw.getVersion() + 1);
        sw.setUpdatedBy(operatorId);
        sw.setReason(truncate(reason, 500));
        ServiceSwitch saved = switchRepository.saveAndFlush(sw);

        auditService.recordRequired(operatorId, AuditEvent.ActorType.OPS, "SERVICE_SWITCH_CHANGED",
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
            if(!OpsSettingPolicy.supported(setting.getKey())) continue;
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

    /** Каталог только рабочих настроек, включая ещё не переопределённые значения. */
    @Transactional(readOnly=true)
    public List<Map<String,Object>> settingCatalog() {
        Map<String,AppSetting> stored=new java.util.HashMap<>();
        for(AppSetting row:settingRepository.findAll()) if(OpsSettingPolicy.supported(row.getKey())) stored.put(row.getKey(),row);
        List<Map<String,Object>> result=new java.util.ArrayList<>();
        for(var spec:OpsSettingPolicy.all()) {
            var setting=stored.get(spec.key());
            String configured=environment.getProperty(spec.key(),spec.fallback());
            var row=new LinkedHashMap<String,Object>();
            row.put("key",spec.key());row.put("valueType",spec.type().name());
            row.put("min",spec.min());row.put("max",spec.max());
            row.put("version",setting==null?0:setting.getVersion());
            row.put("source",setting!=null?"DATABASE":configured!=null?"CONFIG":"UNSET");
            row.put("value",setting!=null?setting.getValue():configured);
            result.add(row);
        }
        return result;
    }

    /** Сериализация с резервированием провайдеров; версия 0 означает отсутствие записи в БД. */
    @Transactional
    public AppSetting setSetting(Long operatorId,String key,String value,String reason,Long expectedVersion) {
        String valid=OpsSettingPolicy.validate(key,value,reason);
        lockSetting(key);
        return persist(operatorId,key,valid,reason,expectedVersion,null);
    }

    @Transactional
    public AppSetting rollback(Long operatorId,String key,long targetVersion,String reason,Long expectedVersion) {
        OpsSettingPolicy.require(key);OpsSettingPolicy.reason(reason);
        lockSetting(key);
        if(expectedVersion==null || targetVersion<1 || targetVersion>=expectedVersion)
            throw new BadRequestException("Выбери ранее сохранённую версию");
        var current=settingRepository.findByKey(key).orElseThrow(()->new ConflictException("Настройка ещё не сохранена"));
        requireVersion(expectedVersion,current.getVersion());
        var candidates=historyRepository.findByKeyAndVersion(key,targetVersion);
        if(candidates.size()!=1) throw new ConflictException("Версия истории отсутствует или неоднозначна");
        String valid=OpsSettingPolicy.validate(key,candidates.getFirst().getNewValue(),reason);
        return persist(operatorId,key,valid,reason,expectedVersion,targetVersion);
    }

    private void lockSetting(String key) {
        budgetLock.acquire();
        if(key.startsWith("app.auth.") || key.startsWith("app.rate-limit.")) authLock.acquire();
    }
    private static void requireVersion(Long expected,long actual) {
        if(expected==null || expected<0) throw new BadRequestException("Укажи expectedVersion");
        if(expected!=actual) throw new ConflictException("Настройка уже изменена. Обнови данные");
    }

    private AppSetting persist(Long operatorId,String key,String value,String reason,Long expectedVersion,Long targetVersion) {
        AppSetting setting = settingRepository.findByKey(key).orElseGet(() -> {
            AppSetting fresh = new AppSetting();
            fresh.setKey(key);
            fresh.setValueType(OpsSettingPolicy.require(key).type());
            fresh.setVersion(0);
            return fresh;
        });
        requireVersion(expectedVersion,setting.getVersion());
        String oldValue = setting.getValue();
        setting.setValue(value);
        setting.setValueType(OpsSettingPolicy.require(key).type());
        setting.setVersion(setting.getVersion() + 1);
        setting.setUpdatedBy(operatorId);
        setting.setReason(truncate(reason, 500));
        AppSetting saved = settingRepository.saveAndFlush(setting);

        AppSettingHistory history = new AppSettingHistory();
        history.setKey(key);
        history.setOldValue(oldValue);
        history.setNewValue(value);
        history.setVersion(saved.getVersion());
        history.setChangedBy(operatorId);
        history.setReason(truncate(reason, 500));
        historyRepository.save(history);

        auditService.recordRequired(operatorId, AuditEvent.ActorType.OPS,
                targetVersion==null?"SETTING_CHANGED":"SETTING_ROLLED_BACK","SETTING",key,
                targetVersion==null?Map.of("version",saved.getVersion()):Map.of("version",saved.getVersion(),"targetVersion",targetVersion));
        return saved;
    }

    public List<Map<String, Object>> settingHistory(String key) {
        OpsSettingPolicy.require(key);
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (AppSettingHistory row : historyRepository.findFirst50ByKeyOrderByVersionDescIdDesc(key)) {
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

    private String truncate(String value, int limit) {
        if (value == null) return null;
        return value.length() > limit ? value.substring(0, limit) : value;
    }
}
