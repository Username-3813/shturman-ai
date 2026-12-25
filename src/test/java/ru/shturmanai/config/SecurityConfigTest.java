package ru.shturmanai.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.repository.RefreshTokenRepository;
import ru.shturmanai.security.JwtAuthenticationFilter;
import ru.shturmanai.security.DemoAccessFilter;
import tools.jackson.databind.json.JsonMapper;
import ru.shturmanai.security.JwtService;
import ru.shturmanai.security.OpsAccessFilter;
import ru.shturmanai.security.RestSecurityErrorHandler;
import ru.shturmanai.security.TotpService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class SecurityConfigTest {
    @Configuration(proxyBeanMethods = false)
    static class Dependencies {
        @Bean JsonMapper jsonMapper() { return JsonMapper.builder().findAndAddModules().build(); }
        @Bean JwtService jwtService() { return mock(JwtService.class); }
        @Bean RefreshTokenRepository sessions() { return mock(RefreshTokenRepository.class); }
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean TotpService totpService() { return new TotpService(); }
        @Bean RestSecurityErrorHandler errorHandler() { return mock(RestSecurityErrorHandler.class); }
    }

    @Test
    void springBuildsChainWithOneOpsFilterAfterJwt() {
        try (var context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.getEnvironment().setActiveProfiles("test");
            context.register(SecurityConfig.class, Dependencies.class);
            context.refresh();
            var filters = context.getBean("securityFilterChain", SecurityFilterChain.class).getFilters();
            var jwt = filters.stream().filter(JwtAuthenticationFilter.class::isInstance).findFirst().orElseThrow();
            var ops = filters.stream().filter(OpsAccessFilter.class::isInstance).toList();
            assertEquals(1, ops.size());
            var demo=filters.stream().filter(DemoAccessFilter.class::isInstance).toList();
            assertEquals(1,demo.size());
            assertTrue(filters.indexOf(demo.getFirst())<filters.indexOf(jwt));
            assertTrue(context.getBeansOfType(DemoAccessFilter.class).isEmpty());
            assertTrue(filters.indexOf(jwt) < filters.indexOf(ops.get(0)));
            assertTrue(context.getBeansOfType(OpsAccessFilter.class).isEmpty());
        }
    }
}
