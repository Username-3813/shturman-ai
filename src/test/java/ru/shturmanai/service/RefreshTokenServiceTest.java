package ru.shturmanai.service;

import ru.shturmanai.entity.RefreshToken;
import ru.shturmanai.entity.User;
import ru.shturmanai.exception.UnauthorizedException;
import ru.shturmanai.repository.RefreshTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock private RefreshTokenRepository repository;
    private RefreshTokenService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new RefreshTokenService(repository, 30);
        user = new User();
        user.setId(7L);
    }

    @Test
    void createStoresHashNotRaw() {
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        when(repository.save(captor.capture())).thenAnswer(inv -> inv.getArgument(0));
        String raw = service.create(user);
        assertThat(raw).isNotBlank();
        assertThat(captor.getValue().getTokenHash()).isNotEqualTo(raw);
        assertThat(captor.getValue().getTokenHash()).hasSize(64);
    }

    @Test
    void consumeReturnsUserAndRevokes() {
        String raw = "raw-token";
        RefreshToken token = new RefreshToken();
        token.setUser(user);
        token.setTokenHash(sha256(raw));
        token.setRevoked(false);
        token.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusDays(10));
        when(repository.findByTokenHash(sha256(raw))).thenReturn(Optional.of(token));
        assertThat(service.consume(raw)).isEqualTo(user);
        assertThat(token.isRevoked()).isTrue();
    }

    @Test
    void consumeUnknownToken() {
        when(repository.findByTokenHash(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.consume("unknown")).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void revokeAllForUser() {
        when(repository.revokeAllByUserId(7L)).thenReturn(3);
        service.revokeAllForUser(7L);
        verify(repository).revokeAllByUserId(7L);
    }

    private static String sha256(String raw) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
