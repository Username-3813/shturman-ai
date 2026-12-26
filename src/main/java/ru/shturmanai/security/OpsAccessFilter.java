package ru.shturmanai.security;

import org.springframework.http.HttpStatus;
import ru.shturmanai.entity.User;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.security.AuthUser;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Защита OPS-контура (ТЗ 5.0, НФТ-007, НФТ-008, КА-042):
 * <ul>
 *   <li>пользовательский JWT без роли OPS не проходит (отдельная аутентификация);</li>
 *   <li>allowlist IP: доступ только с разрешённых адресов/подсетей;</li>
 *   <li>обязательный TOTP-код в заголовке X-OPS-TOTP на каждый запрос;</li>
 *   <li>адрес берётся только от доверенного прокси (X-Forwarded-For без доверия
 *       за пределами allowlist, НФТ-044).</li>
 * </ul>
 */
public class OpsAccessFilter extends OncePerRequestFilter {

    private final TotpService totpService;
    private final UserRepository userRepository;
    private final String allowlist;
    private final ClientIpResolver ipResolver;
    private final boolean totpRequired;

    public OpsAccessFilter(TotpService totpService,
                           UserRepository userRepository,
                           String allowlist,
                           boolean totpRequired, ClientIpResolver ipResolver) {
        this.totpService = totpService;
        this.userRepository = userRepository;
        this.allowlist = allowlist;
        this.ipResolver = ipResolver;
        this.totpRequired = totpRequired;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if(uri==null) return true;
        String path=uri.substring(request.getContextPath().length());
        return !path.equals("/api/v1/ops") && !path.startsWith("/api/v1/ops/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String clientIp = ipResolver.resolve(request);

        // 1. Allowlist IP
        if (!ClientIpResolver.allowed(clientIp, allowlist)) {
            deny(response, HttpStatus.FORBIDDEN, "Доступ к OPS разрешён только с доверенных адресов");
            return;
        }

        // 2. Роль OPS в JWT
        AuthUser auth = ru.shturmanai.security.AuthUser.from(request);
        if (auth == null) {
            deny(response, HttpStatus.UNAUTHORIZED, "Требуется авторизация OPS");
            return;
        }
        User user = userRepository.findById(auth.id()).orElse(null);
        if (user == null || !isOps(user)) {
            deny(response, HttpStatus.FORBIDDEN, "Пользовательский JWT не даёт доступа к OPS (НФТ-007)");
            return;
        }

        // 3. Обязательный TOTP
        if (totpRequired) {
            if (user.getOpsTotpSecret() == null || user.getOpsTotpSecret().isBlank()) {
                deny(response, HttpStatus.FORBIDDEN,
                        "Для OPS-доступа не задан секрет TOTP. Выдайте секрет и включите аутентификатор");
                return;
            }
            String code = request.getHeader("X-OPS-TOTP");
            if (!totpService.verify(user.getOpsTotpSecret(), code)) {
                deny(response, HttpStatus.UNAUTHORIZED, "Требуется действующий код TOTP (заголовок X-OPS-TOTP)");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private boolean isOps(User user) {
        return user.getRole() == ru.shturmanai.entity.Role.OPS
                || user.getRole() == ru.shturmanai.entity.Role.ADMIN;
    }

    private void deny(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":{\"code\":\"FORBIDDEN\",\"message\":\""
                + message.replace("\"", "'") + "\"}}");
    }
}
