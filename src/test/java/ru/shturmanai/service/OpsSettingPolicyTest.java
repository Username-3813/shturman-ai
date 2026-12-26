package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import ru.shturmanai.exception.BadRequestException;
import static org.junit.jupiter.api.Assertions.*;

class OpsSettingPolicyTest {
    @Test
    void acceptsOnlyLiveSettingsAndNormalizesTypedValues() {
        assertEquals("5",OpsSettingPolicy.validate("app.quotas.publication-per-month"," 005 ","Согласовано"));
        assertEquals("true",OpsSettingPolicy.validate("app.catalog.publication-enabled"," TRUE ","Проверена лицензия"));
        assertEquals("0.5",OpsSettingPolicy.validate("app.weather.rebuild-precipitation-mm","0.5000","Порог"));
        assertEquals("1000000000000",OpsSettingPolicy.validate("app.provider-budget.project.month.money-kopecks","1000000000000","Лимит"));
        assertFalse(OpsSettingPolicy.supported("app.jwt.secret"));
        assertFalse(OpsSettingPolicy.supported("app.generation.max-concurrent"));
        assertFalse(OpsSettingPolicy.supported("app.demo.enabled"));
        assertFalse(OpsSettingPolicy.supported("app.rate-limit.places-per-minute"));
    }
    @Test
    void rejectsUnknownSecretAndOutOfBoundsValues() {
        for(String key:java.util.List.of("app.jwt.secret","app.ai.api-key","spring.datasource.password","app.quotas.unknown"))
            assertThrows(BadRequestException.class,()->OpsSettingPolicy.validate(key,"123","Причина"));
        for(String value:java.util.List.of("0","-1","10001","1.5","abc"))
            assertThrows(BadRequestException.class,()->OpsSettingPolicy.validate("app.quotas.ai-chat-per-day",value,"Причина"));
        assertThrows(BadRequestException.class,()->OpsSettingPolicy.validate("app.weather.monitor-interval-hours","2","Причина"));
        assertThrows(BadRequestException.class,()->OpsSettingPolicy.validate("app.catalog.publication-enabled","yes","Причина"));
        assertThrows(BadRequestException.class,()->OpsSettingPolicy.validate("app.trips.max-active","5"," "));
    }
    @Test
    void providerEndpointDoesNotAllowCredentialsOrQueryAndAllKeysFitAuditColumn() {
        String key="app.provider-budget.operation.ai.approved-endpoint";
        assertEquals("https://example.invalid/v1",OpsSettingPolicy.validate(key,"https://example.invalid/v1","Тариф"));
        for(String value:java.util.List.of("https://user:pass@example.invalid/v1","https://example.invalid/v1?key=x","invalid","https://example.invalid/#x"))
            assertThrows(BadRequestException.class,()->OpsSettingPolicy.validate(key,value,"Тариф"));
        assertTrue(OpsSettingPolicy.all().stream().allMatch(s->s.key().length()<=100));
    }
}
