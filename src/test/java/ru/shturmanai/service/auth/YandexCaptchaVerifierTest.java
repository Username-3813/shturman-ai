package ru.shturmanai.service.auth;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class YandexCaptchaVerifierTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test void onlyOkAndExpectedHostAreAccepted() {
        assertTrue(YandexCaptchaVerifier.accepted(json, "{\"status\":\"ok\",\"host\":\"example.com\"}", "example.com"));
        assertFalse(YandexCaptchaVerifier.accepted(json, "{\"status\":\"ok\",\"host\":\"evil.example.com\"}", "example.com"));
        assertFalse(YandexCaptchaVerifier.accepted(json, "{\"status\":\"ok\"}", "example.com"));
        assertFalse(YandexCaptchaVerifier.accepted(json, "{\"status\":\"failed\",\"host\":\"example.com\"}", "example.com"));
    }
}
