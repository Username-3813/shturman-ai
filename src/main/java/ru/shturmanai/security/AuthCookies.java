package ru.shturmanai.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Set;

/** Cookie credentials are host-only. Plain HTTP is allowed only in local dev/test. */
public final class AuthCookies {
    private final boolean secure;
    private final String refreshName;
    private final String csrfName;

    public AuthCookies(String publicBaseUrl, boolean localProfile) {
        URI uri = URI.create(publicBaseUrl);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException("Некорректный PUBLIC_BASE_URL");
        secure = "https".equalsIgnoreCase(uri.getScheme());
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (!secure && !("http".equalsIgnoreCase(uri.getScheme()) && localProfile
                && Set.of("localhost", "127.0.0.1", "[::1]", "::1").contains(host))) {
            throw new IllegalArgumentException("Для авторизации требуется HTTPS; HTTP разрешён только на loopback в dev/test");
        }
        // __Host- requires Secure, Path=/ and no Domain, preventing subdomain cookie injection.
        refreshName = secure ? "__Host-shturman-refresh" : "shturman-dev-refresh";
        csrfName = secure ? "__Host-shturman-csrf" : "shturman-dev-csrf";
    }

    public CookieCsrfTokenRepository csrfRepository() {
        var repository = new CookieCsrfTokenRepository();
        repository.setCookieName(csrfName);
        repository.setHeaderName("X-CSRF-TOKEN");
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> cookie.path("/").secure(secure).httpOnly(true).sameSite("Strict"));
        return repository;
    }

    public String readRefresh(HttpServletRequest request) {
        String found = null;
        if (request.getCookies() == null) return null;
        for (Cookie cookie : request.getCookies()) {
            if (!refreshName.equals(cookie.getName())) continue;
            if (found != null || cookie.getValue() == null || !cookie.getValue().matches("[A-Za-z0-9_-]{43}")) return null;
            found = cookie.getValue();
        }
        return found;
    }

    public void issue(HttpServletResponse response, String token, LocalDateTime expiresAt) {
        long seconds = Math.max(0, Duration.between(LocalDateTime.now(ZoneOffset.UTC), expiresAt).getSeconds());
        write(response, token, seconds);
    }

    public void clear(HttpServletResponse response) { write(response, "", 0); }

    private void write(HttpServletResponse response, String token, long seconds) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(refreshName, token)
                .httpOnly(true).secure(secure).sameSite("Strict").path("/").maxAge(seconds).build().toString());
    }
}
