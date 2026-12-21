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
                                               UserRepository users, RefreshTokenRepository sessions, ClientIpResolver ipResolver,
                                               @Value("${app.ops.ip-allowlist:127.0.0.1/32}") String allowlist,
                                               @Value("${app.ops.totp-required:true}") boolean totpRequired) throws Exception {
    // Только внутри Spring Security, без второй регистрации в контейнере сервлетов.
    var opsAccessFilter = new OpsAccessFilter(totpService, users, allowlist, totpRequired, ipResolver);
    http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                    .authenticationEntryPoint(errorHandler)
                    .accessDeniedHandler(errorHandler))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers("/api/v1/auth/email/**", "/api/v1/auth/risk/**", "/api/v1/auth/logout-all").authenticated()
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
                        "/api/ping",
                        "/swagger-ui.html",
                        "/swagger-ui/**",
                        "/v3/api-docs/**",
                        "/api/v1/auth/**",
                        "/api/v1/share/**",
                        "/api/v1/config").permitAll()
                    .anyRequest().authenticated())
            .addFilterBefore(new JwtAuthenticationFilter(jwtService, users, sessions),
                    UsernamePasswordAuthenticationFilter.class)
            // OPS-контур (НФТ-007): allowlist IP + обязательный TOTP после JWT-фильтра
            .addFilterAfter(opsAccessFilter, UsernamePasswordAuthenticationFilter.class);
    return http.build();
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