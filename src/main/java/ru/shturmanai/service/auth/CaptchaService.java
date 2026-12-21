package ru.shturmanai.service.auth;

import org.springframework.stereotype.Service;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.service.RateLimitService;

@Service
public class CaptchaService {
    private final CaptchaVerifier verifier;
    private final RateLimitService limits;

    public CaptchaService(CaptchaVerifier verifier, RateLimitService limits) {
        this.verifier = verifier;
        this.limits = limits;
    }

    public boolean ready(CaptchaAction action) {
        return verifier.ready(action) && limits.externalLimitsConfigured("captcha");
    }
    public String siteKey(CaptchaAction action) { return ready(action) ? verifier.siteKey(action) : ""; }

    public void verify(CaptchaAction action, String token, String ip) {
        if (!ready(action)) throw new ExternalServiceException("Проверка CAPTCHA временно недоступна");
        if (token == null || token.isBlank() || token.length() > 4096) throw new BadRequestException("Пройди CAPTCHA");
        limits.reserveCaptcha(token, action.name());
        verifier.verify(action, token, ip);
        limits.markCaptchaVerified(token, action.name());
    }
}
