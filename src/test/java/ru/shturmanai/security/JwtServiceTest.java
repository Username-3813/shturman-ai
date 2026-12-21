package ru.shturmanai.security;

import ru.shturmanai.entity.Role;
import ru.shturmanai.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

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
        UUID family = UUID.randomUUID();
        user.invalidateSessions();
        String token = jwtService.generateAccessToken(user, family);
        Optional<AuthUser> parsed = jwtService.parseAccessToken(token);
        assertThat(parsed).isPresent();
        assertThat(parsed.get().id()).isEqualTo(42L);
        assertThat(parsed.get().role()).isEqualTo("USER");
        assertThat(parsed.get().authVersion()).isEqualTo(1L);
        assertThat(parsed.get().familyId()).isEqualTo(family);
    }

    @Test
    void validLegacySignatureWithoutSessionClaimsIsRejected() {
        var key = io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                "test-secret-test-secret-test-secret-test-secret-1234567890".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String old = io.jsonwebtoken.Jwts.builder().subject("42").claim("email", "user@example.com")
                .claim("role", "USER")
                .expiration(new java.util.Date(System.currentTimeMillis() + 60000))
                .signWith(key, io.jsonwebtoken.Jwts.SIG.HS256).compact();
        assertThat(jwtService.parseAccessToken(old)).isEmpty();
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
