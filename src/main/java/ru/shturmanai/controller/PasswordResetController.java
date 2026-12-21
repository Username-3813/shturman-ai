package ru.shturmanai.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.security.ClientIpResolver;
import ru.shturmanai.service.auth.PasswordResetService;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth/password")
public class PasswordResetController {
    private final PasswordResetService reset;
    private final ClientIpResolver ip;

    public PasswordResetController(PasswordResetService reset, ClientIpResolver ip) {
        this.reset = reset;
        this.ip = ip;
    }

    @GetMapping("/config")
    public Map<String,Object> config() {
        return Map.of("enabled", reset.ready(), "captchaSiteKey", reset.siteKey());
    }

    @PostMapping("/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String,String> request(@Valid @RequestBody ResetRequest body, HttpServletRequest request) {
        reset.request(body.email(), body.captchaToken(), ip.resolve(request));
        return Map.of("message", "Если адрес подтверждён, письмо восстановления будет отправлено");
    }

    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@Valid @RequestBody ResetConfirm body, HttpServletRequest request) {
        reset.confirm(body.token(), body.newPassword(), ip.resolve(request));
    }

    public record ResetRequest(@NotBlank @Email @Size(max=255) String email,
                               @NotBlank @Size(max=4096) String captchaToken) {}
    public record ResetConfirm(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String token,
                               @NotBlank @Size(min=8,max=72) @Pattern(regexp="^(?=.*\\p{L})(?=.*\\d).+$") String newPassword) {}
}
