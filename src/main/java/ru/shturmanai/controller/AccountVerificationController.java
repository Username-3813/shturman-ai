package ru.shturmanai.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.security.ClientIpResolver;
import ru.shturmanai.service.RateLimitService;
import ru.shturmanai.service.auth.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AccountVerificationController {
    private final EmailVerificationService email;
    private final CaptchaService captcha;
    private final ClientIpResolver ip;
    private final RateLimitService limits;
    private final AccountRiskService risks;

    public AccountVerificationController(EmailVerificationService email, CaptchaService captcha,
                                         ClientIpResolver ip, RateLimitService limits, AccountRiskService risks) {
        this.email = email;
        this.captcha = captcha;
        this.ip = ip;
        this.limits = limits;
        this.risks = risks;
    }

    @GetMapping("/registration-config")
    public Map<String,Object> registrationConfig() {
        boolean enabled = limits.registrationEnabled() && captcha.ready(CaptchaAction.REGISTER) && email.ready();
        return Map.of("registrationEnabled", enabled,
                "captchaSiteKey", enabled ? captcha.siteKey(CaptchaAction.REGISTER) : "",
                "emailVerificationRequired", true);
    }

    @PostMapping("/email/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestEmail(@AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        email.send(user.id(), ip.resolve(request));
    }

    @PostMapping("/email/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyEmail(@AuthenticationPrincipal AuthUser user, HttpServletRequest request,
                            @Valid @RequestBody EmailCode code) {
        email.verify(user.id(), ip.resolve(request), code.token());
    }

    @GetMapping("/risk/config")
    public Map<String,Object> riskConfig(@AuthenticationPrincipal AuthUser user) {
        risks.challengeId(user.id());
        return Map.of("captchaSiteKey", captcha.siteKey(CaptchaAction.RISK_CHECK));
    }

    @PostMapping("/risk/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyRisk(@AuthenticationPrincipal AuthUser user, HttpServletRequest request,
                           @Valid @RequestBody CaptchaCode code) {
        String address = ip.resolve(request);
        limits.checkVerify(address, user.id());
        var challenge = risks.challengeId(user.id());
        captcha.verify(CaptchaAction.RISK_CHECK, code.token(), address);
        risks.clearAfterCaptcha(user.id(), challenge, code.token());
    }

    public record EmailCode(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String token) {}
    public record CaptchaCode(@NotBlank @Size(max=4096) String token) {}
}
