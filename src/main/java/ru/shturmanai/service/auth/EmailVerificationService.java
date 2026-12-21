package ru.shturmanai.service.auth;

import org.springframework.stereotype.Service;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.service.RateLimitService;

@Service
public class EmailVerificationService {
    private final EmailVerificationStore store;
    private final VerificationMailSender sender;
    private final RateLimitService limits;

    public EmailVerificationService(EmailVerificationStore store, VerificationMailSender sender, RateLimitService limits) {
        this.store = store;
        this.sender = sender;
        this.limits = limits;
    }

    public boolean ready() { return sender.ready() && limits.externalLimitsConfigured("mail"); }

    public void send(long userId, String ip) {
        if (!ready()) throw new ExternalServiceException("Подтверждение почты временно недоступно");
        var prepared = store.prepare(userId, ip);
        if (prepared != null) sender.send(prepared.email(), prepared.token());
    }

    public void verify(long userId, String ip, String token) {
        limits.checkVerify(ip, userId);
        store.verify(userId, token);
    }
}
