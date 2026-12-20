package ru.shturmanai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.shturmanai.entity.AppSetting;
import ru.shturmanai.repository.AppSettingRepository;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Версионированные настройки приложения (ТЗ 5.0: «Настройки хранятся с версиями»).
 * Значение из БД (app_settings) переопределяет значение из application.yml.
 * Каждая запись через OpsService увеличивает версию и попадает в историю.
 * Здесь — только чтение с настройками по умолчанию из конфигурации.
 */
@Service
public class SettingsService {

    private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

    private final AppSettingRepository settingRepository;
    private final org.springframework.core.env.Environment environment;

    public SettingsService(AppSettingRepository settingRepository,
                           org.springframework.core.env.Environment environment) {
        this.settingRepository = settingRepository;
        this.environment = environment;
    }

    /** Целое значение настройки: сначала БД, затем application.yml, затем default. */
    public int getInt(String key, int defaultValue) {
        Optional<AppSetting> row = settingRepository.findByKey(key);
        if (row.isPresent()) {
            try {
                return Integer.parseInt(row.get().getValue().trim());
            } catch (NumberFormatException e) {
                log.warn("Настройка {} в БД не является числом: {}", key, row.get().getValue());
            }
        }
        String fromConfig = environment.getProperty(key);
        if (fromConfig != null && !fromConfig.isBlank()) {
            try {
                return Integer.parseInt(fromConfig.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return defaultValue;
    }

    /** Десятичное значение настройки: сначала БД, затем application.yml, затем default. */
    public BigDecimal getDecimal(String key, BigDecimal defaultValue) {
        Optional<AppSetting> row = settingRepository.findByKey(key);
        if (row.isPresent()) {
            try {
                return new BigDecimal(row.get().getValue().trim());
            } catch (NumberFormatException e) {
                log.warn("Настройка {} в БД не является числом: {}", key, row.get().getValue());
            }
        }
        String fromConfig = environment.getProperty(key);
        if (fromConfig != null && !fromConfig.isBlank()) {
            try {
                return new BigDecimal(fromConfig.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return defaultValue;
    }

    /** Строковое значение настройки: сначала БД, затем application.yml, затем default. */
    public String getString(String key, String defaultValue) {
        Optional<AppSetting> row = settingRepository.findByKey(key);
        if (row.isPresent()) return row.get().getValue();
        String fromConfig = environment.getProperty(key);
        return fromConfig != null && !fromConfig.isBlank() ? fromConfig : defaultValue;
    }

    /** Булево значение настройки: сначала БД, затем application.yml, затем default. */
    public boolean getBool(String key, boolean defaultValue) {
        Optional<AppSetting> row = settingRepository.findByKey(key);
        if (row.isPresent()) {
            String v = row.get().getValue().trim().toLowerCase(java.util.Locale.ROOT);
            if (v.equals("true") || v.equals("1") || v.equals("on")) return true;
            if (v.equals("false") || v.equals("0") || v.equals("off")) return false;
        }
        String fromConfig = environment.getProperty(key);
        if (fromConfig != null && !fromConfig.isBlank()) {
            return fromConfig.trim().equalsIgnoreCase("true") || fromConfig.trim().equals("1");
        }
        return defaultValue;
    }
}
