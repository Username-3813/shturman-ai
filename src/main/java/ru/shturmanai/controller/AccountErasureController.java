package ru.shturmanai.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.AuthCookies;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.security.ClientIpResolver;
import ru.shturmanai.service.AccountErasureService;
import ru.shturmanai.service.RateLimitService;

@RestController
@RequestMapping("/api/v1/users/me")
public class AccountErasureController {
    private final AccountErasureService erasure;
    private final RateLimitService limits;
    private final ClientIpResolver ip;
    private final AuthCookies cookies;
    private final boolean enabled;

    public AccountErasureController(AccountErasureService erasure,RateLimitService limits,
                                    ClientIpResolver ip,AuthCookies cookies,
                                    @Value("${app.account-erasure.enabled:false}") boolean enabled) {
        this.erasure=erasure;
        this.limits=limits;
        this.ip=ip;
        this.cookies=cookies;
        this.enabled=enabled;
    }

    public record ConfirmDeletion(@NotBlank @Size(max=72) String currentPassword,
                                  boolean confirm,boolean deleteOwnedTrips) {}

    @GetMapping("/deletion-preview")
    public AccountErasureService.Preview preview(@AuthenticationPrincipal AuthUser actor) {
        return erasure.preview(actor);
    }

    @PostMapping("/deletion")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthUser actor,
                                       @Valid @RequestBody ConfirmDeletion confirmation,
                                       HttpServletRequest request,HttpServletResponse response) {
        if (actor==null) throw new ru.shturmanai.exception.UnauthorizedException("Требуется авторизация");
        if (!enabled) throw new ru.shturmanai.exception.ExternalServiceException("Удаление аккаунта временно недоступно");
        limits.checkAccountDeletion(ip.resolve(request),actor.id());
        erasure.erase(actor,confirmation.currentPassword(),confirmation.confirm(),confirmation.deleteOwnedTrips());
        cookies.clear(response);
        return ResponseEntity.noContent().build();
    }
}
