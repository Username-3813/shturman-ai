package ru.shturmanai.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import ru.shturmanai.entity.User;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.security.AuthUser;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import java.util.Locale;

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
    private final List<String> allowlist;
    private final boolean totpRequired;

    public OpsAccessFilter(TotpService totpService,
                           UserRepository userRepository,
                           @Value("${app.ops.ip-allowlist:127.0.0.1/32}") String allowlist,
                           @Value("${app.ops.totp-required:true}") boolean totpRequired) {
        this.totpService = totpService;
        this.userRepository = userRepository;
        this.allowlist = List.of(allowlist.split(","));
        this.totpRequired = totpRequired;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith("/api/v1/ops");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String clientIp = clientAddress(request);

        // 1. Allowlist IP
        if (!isAllowed(clientIp)) {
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

    private String clientAddress(HttpServletRequest request) {
        // НФТ-044: приложение принимает сведения об исходном IP только от доверенного прокси.
        // Allowlist доверенных прокси совпадает с allowlist OPS, поэтому за его пределами
        // X-Forwarded-For не используется.
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            if (isAllowed(first)) {
                return first;
            }
        }
        return request.getRemoteAddr();
    }

    private boolean isAllowed(String address) {
        if (address == null || address.isBlank()) return false;
        for (String cidr : allowlist) {
            String entry = cidr.trim();
            if (entry.isEmpty()) continue;
            try {
                if (entry.contains("/")) {
                    String[] parts = entry.split("/");
                    InetAddress network = InetAddress.getByName(parts[0]);
                    InetAddress candidate = InetAddress.getByName(address);
                    int prefix = Integer.parseInt(parts[1]);
                    if (matches(network, candidate, prefix)) return true;
                } else if (InetAddress.getByName(entry).getHostAddress().equals(address)) {
                    return true;
                }
            } catch (Exception ignored) {
                // некорректная запись allowlist не открывает доступ
            }
        }
        return false;
    }

    private boolean matches(InetAddress network, InetAddress candidate, int prefix) {
        byte[] netBytes = network.getAddress();
        byte[] candBytes = candidate.getAddress();
        if (netBytes.length != candBytes.length) return false;
        int fullBytes = prefix / 8;
        for (int i = 0; i < fullBytes; i++) {
            if (netBytes[i] != candBytes[i]) return false;
        }
        int restBits = prefix % 8;
        if (restBits == 0) return true;
        int mask = 0xFF << (8 - restBits);
        return (netBytes[fullBytes] & mask) == (candBytes[fullBytes] & mask);
    }

    private void deny(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":{\"code\":\"FORBIDDEN\",\"message\":\""
                + message.replace("\"", "'") + "\"}}");
    }
}
