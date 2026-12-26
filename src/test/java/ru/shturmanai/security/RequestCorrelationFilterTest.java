package ru.shturmanai.security;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class RequestCorrelationFilterTest {
    @Test
    void generatedIdIsNotClientInputAndIsRemovedAfterRequest() throws Exception {
        var filter = new RequestCorrelationFilter();
        var request = new MockHttpServletRequest();
        request.addHeader(RequestCorrelationFilter.HEADER,"untrusted-secret");
        var response = new MockHttpServletResponse();
        try {
            MDC.remove(RequestCorrelationFilter.MDC_KEY);
            filter.doFilter(request,response,(req,res)->{
                String id = MDC.get(RequestCorrelationFilter.MDC_KEY);
                assertEquals(UUID.fromString(id).toString(),id);
                assertEquals(id,response.getHeader(RequestCorrelationFilter.HEADER));
                assertNotEquals("untrusted-secret",id);
            });
            assertNull(MDC.get(RequestCorrelationFilter.MDC_KEY));
            var other = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest(),other,(req,res)->{});
            assertNotEquals(response.getHeader(RequestCorrelationFilter.HEADER),other.getHeader(RequestCorrelationFilter.HEADER));
        } finally {MDC.remove(RequestCorrelationFilter.MDC_KEY);}
    }

    @Test
    void failureRestoresPreviousMdcValue() {
        var filter = new RequestCorrelationFilter();
        MDC.put(RequestCorrelationFilter.MDC_KEY,"previous");
        try {
            assertThrows(ServletException.class,()->filter.doFilter(new MockHttpServletRequest(),new MockHttpServletResponse(),
                    (req,res)->{throw new ServletException("test");}));
            assertEquals("previous",MDC.get(RequestCorrelationFilter.MDC_KEY));
        } finally {MDC.remove(RequestCorrelationFilter.MDC_KEY);}
    }
}
