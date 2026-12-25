package ru.shturmanai.security;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class DemoRateLimiterTest {
    private static final class MutableClock extends Clock {
        Instant now=Instant.ofEpochSecond(125);
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
        @Override public Instant instant(){return now;}
    }

    @Test
    void perIpAndGlobalLimitsResetAtMinuteBoundary() {
        var clock=new MutableClock();var limits=new DemoRateLimiter(2,3,clock);
        assertEquals(0,limits.retryAfter("a"));assertEquals(0,limits.retryAfter("a"));
        assertEquals(55,limits.retryAfter("a"));
        assertEquals(0,limits.retryAfter("b"));assertEquals(55,limits.retryAfter("c"));
        clock.now=Instant.ofEpochSecond(180);
        assertEquals(0,limits.retryAfter("a"));assertEquals(0,limits.retryAfter("b"));
    }

    @Test
    void concurrentRequestsCannotExceedGlobalLimit() throws Exception {
        var limits=new DemoRateLimiter(2,5,Clock.fixed(Instant.ofEpochSecond(125),ZoneOffset.UTC));
        var accepted=new AtomicInteger();
        try(var pool=Executors.newFixedThreadPool(8)) {
            var futures=new java.util.ArrayList<Future<?>>();
            for(int i=0;i<30;i++) {
                String ip="ip-"+i;
                futures.add(pool.submit(()->{if(limits.retryAfter(ip)==0)accepted.incrementAndGet();}));
            }
            for(var f:futures) f.get(5,TimeUnit.SECONDS);
        }
        assertEquals(5,accepted.get());
    }

    @Test
    void rejectsUnsafeLimitConfiguration() {
        var clock=Clock.systemUTC();
        assertThrows(IllegalArgumentException.class,()->new DemoRateLimiter(0,100,clock));
        assertThrows(IllegalArgumentException.class,()->new DemoRateLimiter(10,9,clock));
        assertThrows(IllegalArgumentException.class,()->new DemoRateLimiter(5,10001,clock));
    }
}
