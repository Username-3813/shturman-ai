package ru.shturmanai.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.repository.RefreshTokenRepository;
import ru.shturmanai.security.OpsAccessFilter;
import ru.shturmanai.security.AuthCookies;
import ru.shturmanai.security.DemoAccessFilter;
import ru.shturmanai.security.DemoRateLimiter;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import ru.shturmanai.security.ClientIpResolver;
import ru.shturmanai.security.TotpService;
import ru.shturmanai.security.JwtAuthenticationFilter;
import ru.shturmanai.security.JwtService;
import ru.shturmanai.security.RestSecurityErrorHandler;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                               JwtService jwtService,
                                               RestSecurityErrorHandler errorHandler,
                                               TotpService totpService,
                                               UserRepository users, RefreshTokenRepository sessions, ClientIpResolver ipResolver, AuthCookies authCookies,
                                               @Value("${app.ops.ip-allowlist:127.0.0.1/32}") String allowlist,
                                               @Value("${app.ops.totp-required:true}") boolean totpRequired,
                                               JsonMapper jsonMapper,
                                               @Value("${app.demo.enabled:true}") boolean demoEnabled,
                                               @Value("${app.demo.ip-per-minute:60}") int demoIpLimit,
                                               @Value("${app.demo.global-per-minute:600}") int demoGlobalLimit) throws Exception {
    // Только внутри Spring Security, без второй регистрации в контейнере сервлетов.
    var opsAccessFilter = new OpsAccessFilter(totpService, users, allowlist, totpRequired, ipResolver);
    http
            .csrf(csrf -> csrf
                    .csrfTokenRepository(authCookies.csrfRepository())
                    // All auth mutations, including login CSRF. Other APIs accept only explicit Bearer.
                    .requireCsrfProtectionMatcher(new AndRequestMatcher(CsrfFilter.DEFAULT_CSRF_MATCHER,
                            PathPatternRequestMatcher.pathPattern("/api/v1/auth/**"))))
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                    .authenticationEntryPoint(errorHandler)
                    .accessDeniedHandler(errorHandler))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf", "/api/v1/auth/registration-config",
                            "/api/v1/auth/password/config", "/api/v1/share/{token}",
                            "/api/v1/public-routes", "/api/v1/public-routes/{id}",
                            "/api/v1/demo/templates", "/api/v1/demo/templates/{id}").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register",
                            "/api/v1/auth/refresh", "/api/v1/auth/logout",
                            "/api/v1/auth/password/request", "/api/v1/auth/password/confirm",
                            "/api/v1/demo/action", "/api/v1/demo/chat").permitAll()
                    .requestMatchers("/actuator","/actuator/**").denyAll()
                    .requestMatchers("/api/v1/ops/**").hasAnyRole("OPS", "ADMIN")
                    .requestMatchers(
                        "/",
                        "/index.html",
                        "/css/**",
                        "/js/**",
                        "/img/**",
                        "/icons/**",
                        "/favicon.ico",
                        "/manifest.json",
                        "/sw.js",
                        "/share/**",
                        "/api/ping","/api/live",
                        "/swagger-ui.html",
                        "/swagger-ui/**",
                        "/v3/api-docs/**",
                        "/api/v1/config").permitAll()
                    .anyRequest().authenticated())
            .addFilterBefore(new JwtAuthenticationFilter(jwtService, users, sessions),
                    UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(new DemoAccessFilter(demoEnabled,new DemoRateLimiter(demoIpLimit,demoGlobalLimit,Clock.systemUTC()),ipResolver,jsonMapper),
                    JwtAuthenticationFilter.class)
            // OPS-контур (НФТ-007): allowlist IP + обязательный TOTP после JWT-фильтра
            .addFilterAfter(opsAccessFilter, UsernamePasswordAuthenticationFilter.class);
    return http.build();
}

    @Bean
    public AuthCookies authCookies(@Value("${app.public-base-url:http://127.0.0.1}") String base, Environment env) {
        boolean localProfile = env.acceptsProfiles(Profiles.of("dev", "test"))
                && !env.acceptsProfiles(Profiles.of("prod", "staging"));
        return new AuthCookies(base, localProfile);
    }

    @Bean
    public ClientIpResolver clientIpResolver(@Value("${app.auth.trusted-proxies:}") String trustedProxies) {
        return new ClientIpResolver(trustedProxies);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
        }
}