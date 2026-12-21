package ru.shturmanai.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class AuthCookiesTest {
    private static final String RAW = "A".repeat(43);

    @Test
    void httpsUsesHostPrefixHttpOnlySecureStrictAndCorrectDeletion() {
        var cookies = new AuthCookies("https://example.test", false);
        var response = new MockHttpServletResponse();
        cookies.issue(response, RAW, LocalDateTime.now(ZoneOffset.UTC).plusDays(2));
        String set = response.getHeader("Set-Cookie");
        assertNotNull(set);
        assertTrue(set.startsWith("__Host-shturman-refresh=" + RAW));
        for (String part : new String[]{"Path=/", "Secure", "HttpOnly", "SameSite=Strict", "Max-Age="})
            assertTrue(set.contains(part), set);
        assertFalse(set.contains("Domain="));
        var cleared = new MockHttpServletResponse();
        cookies.clear(cleared);
        assertTrue(cleared.getHeader("Set-Cookie").contains("Max-Age=0"));
        assertTrue(cleared.getHeader("Set-Cookie").contains("Secure"));
    }

    @Test
    void csrfUsesSeparateHostOnlyCookieAndHeader() {
        var cookies = new AuthCookies("https://example.test", false);
        var repo = cookies.csrfRepository();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var csrf = repo.generateToken(request);
        repo.saveToken(csrf, request, response);
        assertEquals("X-CSRF-TOKEN", csrf.getHeaderName());
        String header = response.getHeader("Set-Cookie");
        assertTrue(header.startsWith("__Host-shturman-csrf="), header);
        var cookie = response.getCookie("__Host-shturman-csrf");
        assertNotNull(cookie);
        assertEquals("/", cookie.getPath());
        assertTrue(cookie.getSecure());
        assertTrue(cookie.isHttpOnly());
        assertEquals("Strict", cookie.getAttribute("SameSite"));
        assertNull(cookie.getDomain());
        assertFalse(header.contains("Domain="));
    }

    @Test
    void devHttpOnlyLoopbackAndAmbiguousOrMalformedCredentialsDenied() {
        assertThrows(IllegalArgumentException.class, () -> new AuthCookies("http://example.test", true));
        assertThrows(IllegalArgumentException.class, () -> new AuthCookies("http://127.0.0.1", false));
        var cookies = new AuthCookies("http://127.0.0.1:18080", true);
        var request = new MockHttpServletRequest();
        request.setCookies(new Cookie("shturman-dev-refresh", RAW));
        assertEquals(RAW, cookies.readRefresh(request));
        request.setCookies(new Cookie("shturman-dev-refresh", RAW), new Cookie("shturman-dev-refresh", RAW));
        assertNull(cookies.readRefresh(request));
        request.setCookies(new Cookie("shturman-dev-refresh", "incorrect"));
        assertNull(cookies.readRefresh(request));
    }
}
