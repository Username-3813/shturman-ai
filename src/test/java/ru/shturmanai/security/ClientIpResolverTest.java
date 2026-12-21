package ru.shturmanai.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class ClientIpResolverTest {
    @Test void untrustedPeerCannotSpoofAddressForOpsOrRates() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.1");
        request.addHeader("X-Real-IP", "127.0.0.1");
        request.addHeader("X-Forwarded-For", "127.0.0.1");
        assertEquals("192.0.2.1", new ClientIpResolver("127.0.0.1/32").resolve(request));
        assertFalse(ClientIpResolver.allowed("192.0.2.1", "127.0.0.1/32"));
        assertFalse(ClientIpResolver.allowed("192.0.2.1", "192.0.2.0/-1"));
        assertFalse(ClientIpResolver.allowed("192.0.2.1", "192.0.2.0/99"));
    }

    @Test void trustedProxyUsesOnlyOverwrittenSingleRealIpHeader() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Real-IP", "192.0.2.2");
        request.addHeader("X-Forwarded-For", "127.0.0.1, 192.0.2.2");
        assertEquals("192.0.2.2", new ClientIpResolver("127.0.0.1/32").resolve(request));
        assertTrue(ClientIpResolver.allowed("192.0.2.2", "192.0.2.0/24"));
        request.removeHeader("X-Real-IP");
        assertEquals("unknown", new ClientIpResolver("127.0.0.1/32").resolve(request));
    }
}
