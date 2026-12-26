package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import ru.shturmanai.config.ExternalIntegrations;
import ru.shturmanai.controller.ConfigController;
import ru.shturmanai.service.auth.CaptchaAction;
import ru.shturmanai.service.auth.YandexCaptchaVerifier;
import ru.shturmanai.service.provider.ProviderBudgetPolicy;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StagingIsolationTest {
    private static StandardEnvironment environment(String... profiles) {
        var env = new StandardEnvironment();
        env.setActiveProfiles(profiles);
        env.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "app.auth.captcha.enabled", true,
                "app.auth.captcha.registration.secret", "captcha-private",
                "app.auth.captcha.registration.site-key", "captcha-public",
                "app.auth.captcha.registration.host", "staging.example.invalid")));
        return env;
    }

    @Test
    void stagingBlocksProviderReservationsEvenIfRestoredDatabaseEnablesThem() {
        var env = environment("staging", "prod");
        var settings = new SettingsService(null, env) {
            @Override public String getString(String key, String fallback) {
                // Проверяем, что в Staging даже чтение восстановленной записи не требуется.
                throw new AssertionError("Настройка БД не имеет права снять ограничение");
            }
        };
        assertFalse(ExternalIntegrations.liveAllowed(env));
        assertFalse(new ProviderBudgetPolicy(settings, env).globallyEnabled());
    }

    @Test
    void ordinaryProfileStillRequiresProviderBudgetSetting() {
        var env = environment("test");
        var settings = new SettingsService(null, env) {
            @Override public String getString(String key, String fallback) {return "true";}
        };
        assertTrue(new ProviderBudgetPolicy(settings, env).globallyEnabled());
        var disabled = new SettingsService(null, env) {
            @Override public String getString(String key, String fallback) {return "false";}
        };
        assertFalse(new ProviderBudgetPolicy(disabled, env).globallyEnabled());
    }

    @Test
    void stagingNeverReturnsBrowserMapKeyEvenWhenConfirmed() {
        var stage = new ConfigController("map-client","https://staging.example.invalid",true,"server-private", environment("staging"));
        var prod = new ConfigController("map-client","https://example.invalid",true,"server-private", environment("prod"));
        assertEquals("", stage.config().getBody().get("mapApiKey"));
        assertEquals("map-client", prod.config().getBody().get("mapApiKey"));
        assertFalse(stage.config().getBody().toString().contains("server-private"));
    }

    @Test
    void stagingCannotEnableCaptchaWithRealLookingConfiguration() {
        var verifier = new YandexCaptchaVerifier(environment("staging"), JsonMapper.builder().build());
        assertFalse(verifier.ready(CaptchaAction.REGISTER));
        assertEquals("", verifier.siteKey(CaptchaAction.REGISTER));
        assertThrows(ru.shturmanai.exception.ExternalServiceException.class,
                () -> verifier.verify(CaptchaAction.REGISTER,"token","127.0.0.1"));
    }
}
