package ru.shturmanai.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

class DemoAccessFilterTest {
    private final JsonMapper json=JsonMapper.builder().findAndAddModules().build();
    private DemoAccessFilter filter(boolean enabled,int perIp,int global) {
        return new DemoAccessFilter(enabled,new DemoRateLimiter(perIp,global,
                Clock.fixed(Instant.ofEpochSecond(125),ZoneOffset.UTC)),new ClientIpResolver(""),json);
    }
    private MockHttpServletRequest request(String method,String path) {
        var request=new MockHttpServletRequest(method,path);
        request.setRemoteAddr("127.0.0.1");
        return request;
    }

    @Test
    void validBodyReachesControllerAndIsNotCached() throws Exception {
        var filter=filter(true,10,20);var request=request("POST","/api/v1/demo/chat");
        byte[] body="{\"message\":\"Казань\"}".getBytes(StandardCharsets.UTF_8);
        request.setContent(body);
        var response=new MockHttpServletResponse();var chain=new MockFilterChain();
        filter.doFilter(request,response,chain);
        var wrapped=(jakarta.servlet.http.HttpServletRequest)chain.getRequest();
        assertNotNull(wrapped);assertEquals(body.length,wrapped.getContentLength());
        assertArrayEquals(body,wrapped.getInputStream().readAllBytes());
        assertEquals("no-store",response.getHeader("Cache-Control"));
    }

    @Test
    void oversizedKnownAndUnknownLengthBodiesNeverReachController() throws Exception {
        var filter=filter(true,10,20);
        for(boolean unknown:new boolean[]{false,true}) {
            MockHttpServletRequest request=unknown?new MockHttpServletRequest("POST","/api/v1/demo/action") {
                @Override public int getContentLength(){return -1;}
                @Override public long getContentLengthLong(){return -1;}
            }:request("POST","/api/v1/demo/action");
            request.setRemoteAddr("127.0.0.1");
            request.setContent(new byte[DemoAccessFilter.MAX_BODY_BYTES+1]);
            var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            filter.doFilter(request,response,chain);
            assertEquals(413,response.getStatus());assertNull(chain.getRequest());
            assertEquals("DEMO_BODY_TOO_LARGE",json.readTree(new String(response.getContentAsByteArray(),StandardCharsets.UTF_8)).path("code").asString());
        }
    }

    @Test
    void disabledDemoAllowsOnlyCatalogAndDoesNotAffectRealApis() throws Exception {
        var filter=filter(false,10,20);
        var catalog=new MockFilterChain();
        filter.doFilter(request("GET","/api/v1/demo/templates"),new MockHttpServletResponse(),catalog);
        assertNotNull(catalog.getRequest());
        var disabled=new MockHttpServletResponse();var blocked=new MockFilterChain();
        filter.doFilter(request("GET","/api/v1/demo/templates/spb"),disabled,blocked);
        assertEquals(503,disabled.getStatus());assertNull(blocked.getRequest());
        var real=new MockFilterChain();
        filter.doFilter(request("POST","/api/v1/trips"),new MockHttpServletResponse(),real);
        assertNotNull(real.getRequest());
    }

    @Test
    void rateLimitRejectsBeforeBodyParsingWithRetryAfterAndIgnoresSpoofedHeader() throws Exception {
        var filter=filter(true,1,5);
        var first=request("GET","/api/v1/demo/templates");first.addHeader("X-Real-IP","203.0.113.1");
        filter.doFilter(first,new MockHttpServletResponse(),new MockFilterChain());
        var second=request("POST","/api/v1/demo/chat");second.addHeader("X-Real-IP","203.0.113.2");
        second.setContent(new byte[DemoAccessFilter.MAX_BODY_BYTES+1]);
        var response=new MockHttpServletResponse();var chain=new MockFilterChain();
        filter.doFilter(second,response,chain);
        assertEquals(429,response.getStatus());assertEquals("55",response.getHeader("Retry-After"));
        assertNull(chain.getRequest());
    }
}
