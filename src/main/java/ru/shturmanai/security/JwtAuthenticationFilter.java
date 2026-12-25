package ru.shturmanai.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.repository.RefreshTokenRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;

    private final UserRepository users;
    private final RefreshTokenRepository sessions;

    public JwtAuthenticationFilter(JwtService jwtService, UserRepository users, RefreshTokenRepository sessions) {
        this.jwtService = jwtService;
        this.users = users;
        this.sessions = sessions;
    }

    /** Демо полностью публичное и не проверяет сессии даже при случайном Bearer. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return DemoAccessFilter.isDemoPath(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith(BEARER_PREFIX)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            jwtService.parseAccessToken(token).filter(user -> {
                // Каждый запрос проверяет актуальную версию и действующее семейство.
                // При сбое БД исключение не пропускает запрос к защищённому ресурсу.
                return users.findById(user.id())
                        .filter(row -> row.getAuthVersion() == user.authVersion()
                                && row.getRole().name().equals(user.role()))
                        .isPresent()
                        && sessions.existsByUser_IdAndFamilyIdAndRevokedFalseAndExpiresAtAfter(
                                user.id(), user.familyId(), LocalDateTime.now(ZoneOffset.UTC));
            }).ifPresent(user -> {
                var authentication = new UsernamePasswordAuthenticationToken(
                        user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role())));
                SecurityContextHolder.getContext().setAuthentication(authentication);
            });
        }
        filterChain.doFilter(request, response);
    }
}