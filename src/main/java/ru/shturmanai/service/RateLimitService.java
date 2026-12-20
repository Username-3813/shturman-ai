package ru.shturmanai.service;

import ru.shturmanai.exception.TooManyRequestsException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class RateLimitService {

    private final int loginPerMinute;
    private final int registerPerMinute;

    private final Cache<String, Bucket> loginBuckets = newCache();
    private final Cache<String, Bucket> registerBuckets = newCache();

    public RateLimitService(@Value("${app.rate-limit.login-per-minute}") int loginPerMinute,
                            @Value("${app.rate-limit.register-per-minute}") int registerPerMinute) {
        this.loginPerMinute = loginPerMinute;
        this.registerPerMinute = registerPerMinute;
    }

    public void checkLogin(String ip) {
        check(loginBuckets, ip, loginPerMinute);
    }

    public void checkRegister(String ip) {
        check(registerBuckets, ip, registerPerMinute);
    }

    private void check(Cache<String, Bucket> buckets, String ip, int limit) {
        Bucket bucket = buckets.get(ip, key -> Bucket.builder()
                .addLimit(l -> l.capacity(limit).refillIntervally(limit, Duration.ofMinutes(1)))
                .build());

        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long seconds = Math.max(1, (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L);
            throw new TooManyRequestsException(
                    "Слишком много попыток. Повтори через " + seconds + " сек.", seconds);
        }
    }

    private static Cache<String, Bucket> newCache() {
        return Caffeine.newBuilder()
                .expireAfterAccess(Duration.ofMinutes(10))
                .maximumSize(100_000)
                .build();
    }
}