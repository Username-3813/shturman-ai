package ru.shturmanai.exception;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import ru.shturmanai.dto.response.ErrorResponse;
import ru.shturmanai.security.RestSecurityErrorHandler;
import ru.shturmanai.service.quota.QuotaType;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ErrorContractV49Test {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/test");
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void stableDomainCodesAndRetryAfter() {
        assertEquals("ROUTE_CHANGED", handler.handleRouteChanged(new RouteChangedException("version"), request).getBody().code());
        assertEquals("WEATHER_PREVIEW_EXPIRED", handler.handleRouteChanged(new RouteChangedException("WEATHER_PREVIEW_EXPIRED: forecast"), request).getBody().code());
        assertEquals("GENERATION_IN_PROGRESS", handler.handleConflict(new ConflictException("GENERATION_IN_PROGRESS: wait"), request).getBody().code());
        assertEquals("CONFLICT", handler.handleConflict(new ConflictException("other"), request).getBody().code());
        assertEquals("NOT_FOUND", handler.handleNotFound(new NotFoundException("not found"), request).getBody().code());
        var quota = handler.handleQuota(new QuotaExceededException(QuotaType.AI_CHAT, Instant.now().plusSeconds(120), false), request);
        assertEquals(429, quota.getStatusCode().value());
        assertEquals("RATE_LIMITED", quota.getBody().code());
        assertTrue(Long.parseLong(quota.getHeaders().getFirst("Retry-After")) >= 1);
    }

    @Test
    void validationCodeDistinguishesFieldErrors() {
        assertEquals("VALIDATION_ERROR", new ErrorResponse(Instant.EPOCH, 400, "Bad Request", "invalid", "/test",
                List.of(new ErrorResponse.FieldErrorDetail("city", "required"))).code());
        assertEquals("BAD_REQUEST", new ErrorResponse(Instant.EPOCH, 400, "Bad Request", "invalid", "/test", List.of()).code());
    }

    @Test
    void securityErrorsUseSameShape() throws Exception {
        var security = new RestSecurityErrorHandler(json);
        var unauth = new MockHttpServletResponse();
        security.commence(request, unauth, new InsufficientAuthenticationException("test"));
        assertEquals(401, unauth.getStatus());
        assertEquals("AUTH_REQUIRED", json.readTree(unauth.getContentAsString()).get("code").asText());
        var forbidden = new MockHttpServletResponse();
        security.handle(request, forbidden, new AccessDeniedException("test"));
        assertEquals(403, forbidden.getStatus());
        assertEquals("FORBIDDEN", json.readTree(forbidden.getContentAsString()).get("code").asText());
        var csrf = new MockHttpServletResponse();
        security.handle(request, csrf, new MissingCsrfTokenException(null));
        assertEquals(403, csrf.getStatus());
        assertEquals("CSRF_FAILED", json.readTree(csrf.getContentAsString()).get("code").asText());
    }
}
