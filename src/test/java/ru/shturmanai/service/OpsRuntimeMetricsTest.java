package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import ru.shturmanai.service.provider.ProviderOperation;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

class OpsRuntimeMetricsTest {
    @Test
    void runtimeAggregatesStatusWithoutPathsAndSeparatesDeniedFromFailed() {
        var registry=new SimpleMeterRegistry();
        try {
            var beans=new DefaultListableBeanFactory();beans.registerSingleton("registry",registry);
            var metrics=new OpsRuntimeMetrics(beans.getBeanProvider(MeterRegistry.class));
            registry.timer("http.server.requests","status","200","uri","/private").record(Duration.ofMillis(4));
            registry.timer("http.server.requests","status","503","uri","/private").record(Duration.ofMillis(4));
            registry.timer("http.server.requests","status","400","uri","/private").record(Duration.ofMillis(4));
            metrics.denied(ProviderOperation.AI_COMPLETION);
            metrics.finished(ProviderOperation.AI_COMPLETION,false);metrics.finished(ProviderOperation.AI_COMPLETION,true);
            var result=metrics.snapshot();
            assertTrue(result.httpMetricsAvailable());assertEquals(3L,result.httpRequests());
            assertEquals(1L,result.http4xx());assertEquals(1L,result.http5xx());
            var ai=result.providers().stream().filter(p->p.operation().equals("AI_COMPLETION")).findFirst().orElseThrow();
            assertEquals(1L,ai.deniedBeforeSend());assertEquals(1L,ai.exceptions());assertEquals(1L,ai.returned());
            assertFalse(result.toString().contains("/private"));
        } finally {registry.close();}
    }
    @Test
    void rollingWindowAndAgeHaveBoundaries() {
        OpsOverviewService.validateDays(1);OpsOverviewService.validateDays(7);OpsOverviewService.validateDays(30);
        assertThrows(ru.shturmanai.exception.BadRequestException.class,()->OpsOverviewService.validateDays(31));
        var now=LocalDateTime.of(2027,1,1,12,0);
        assertNull(OpsOverviewService.age(now,null));
        assertEquals(Long.valueOf(0),OpsOverviewService.age(now,now.plusSeconds(5)));
        assertEquals(Long.valueOf(60),OpsOverviewService.age(now,now.minusSeconds(60)));
    }
}
