package ru.shturmanai.security;

import ru.shturmanai.entity.Role;
import ru.shturmanai.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class JwtServiceTest {

    private JwtService jwtService;
    private User user;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService("test-secret-test-secret-test-secret-test-secret-1234567890", 30);
        user = new User();
        user.setId(42L);
        user.setEmail("user@example.com");
        user.setRole(Role.USER);
    }

    @Test
    void generateAndParseRoundTrip() {
        String token = jwtService.generateAccessToken(user);
        Optional<AuthUser> parsed = jwtService.parseAccessToken(token);
        assertThat(parsed).isPresent();
        assertThat(parsed.get().id()).isEqualTo(42L);
        assertThat(parsed.get().role()).isEqualTo("USER");
    }

    @Test
    void invalidTokenReturnsEmpty() {
        assertThat(jwtService.parseAccessToken("not.a.valid.jwt")).isEmpty();
    }

    @Test
    void nullTokenReturnsEmpty() {
        assertThat(jwtService.parseAccessToken(null)).isEmpty();
    }
}
