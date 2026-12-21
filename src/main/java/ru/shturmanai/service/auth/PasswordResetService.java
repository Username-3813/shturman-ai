package ru.shturmanai.service.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.service.RateLimitService;

import java.net.URI;
import java.util.concurrent.Executor;

@Service
public class PasswordResetService {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private final PasswordResetStore store;
    private final CaptchaService captcha;
    private final VerificationMailSender sender;
    private final RateLimitService limits;
    private final Executor mailExecutor;
    private final String base;

    public PasswordResetService(PasswordResetStore store, CaptchaService captcha, VerificationMailSender sender,
                                RateLimitService limits, @Qualifier("passwordResetMailExecutor") Executor mailExecutor,
                                @Value("${app.public-base-url:http://localhost:8080}") String publicBaseUrl) {
        this.store = store;
        this.captcha = captcha;
        this.sender = sender;
        this.limits = limits;
        this.mailExecutor = mailExecutor;
        this.base = verifiedBase(publicBaseUrl);
    }

    public boolean ready() {
        return base != null && captcha.ready(CaptchaAction.PASSWORD_RESET) && sender.ready()
                && limits.externalLimitsConfigured("mail");
    }

    public String siteKey() { return ready() ? captcha.siteKey(CaptchaAction.PASSWORD_RESET) : ""; }

    public void request(String email, String captchaToken, String ip) {
        limits.checkPasswordResetRequest(ip, email);
        if (!ready()) throw new ExternalServiceException("Восстановление пароля временно недоступно");
        captcha.verify(CaptchaAction.PASSWORD_RESET, captchaToken, ip);
        var prepared = store.prepare(email, captchaToken, ip);
        // Для любого адреса один и тот же HTTP-ответ; SMTP не задерживает ответ известному пользователю.
        // В очереди токен существует только в памяти; при сбое повтор запрашивает сам пользователь.
        try {
            mailExecutor.execute(() -> {
                if (prepared == null) return;
                try {
                    // Фрагмент не отправляется HTTP-серверу и не попадает в стандартный access log.
                    sender.sendPasswordReset(prepared.email(), base + "/#/reset-password?token=" + prepared.token());
                } catch (RuntimeException e) {
                    log.warn("Не удалось отправить письмо восстановления пароля");
                }
            });
        } catch (RuntimeException e) {
            log.warn("Очередь писем восстановления недоступна");
        }
    }

    public void confirm(String token, String password, String ip) {
        limits.checkPasswordResetConfirm(ip, token);
        store.confirm(token, password);
    }

    static String verifiedBase(String value) {
        try {
            URI uri = URI.create(value.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) return null;
            return uri.toString().replaceAll("/+$", "");
        } catch (RuntimeException e) { return null; }
    }
}
