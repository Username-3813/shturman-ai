package ru.shturmanai.service;

import ru.shturmanai.entity.RefreshToken;
import ru.shturmanai.entity.User;
import ru.shturmanai.repository.UserRepository;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock private RefreshTokenRepository repository;
    @Mock private UserRepository users;
    @Mock private AuditService audit;
    private RefreshTokenService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new RefreshTokenService(repository, users, audit, 30, 90);
        user = new User();
        user.setId(7L);
    }

    @Test
    void createStoresHashNotRaw() {
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        when(repository.save(captor.capture())).thenAnswer(inv -> inv.getArgument(0));
        var issued = service.create(user);
        String raw = issued.rawToken();
        assertThat(raw).isNotBlank();
        assertThat(captor.getValue().getTokenHash()).isNotEqualTo(raw);
        assertThat(captor.getValue().getTokenHash()).hasSize(64);
        assertThat(captor.getValue().getFamilyId()).isEqualTo(issued.familyId());
        assertThat(captor.getValue().getExpiresAt()).isBefore(captor.getValue().getFamilyExpiresAt());
    }

    private RefreshToken oldToken(String raw) {
        RefreshToken token = new RefreshToken();
        token.setUser(user);
        token.setTokenHash(sha256(raw));
        token.setFamilyId(UUID.randomUUID());
        token.setRevoked(false);
        var now = LocalDateTime.now(ZoneOffset.UTC);
        token.setExpiresAt(now.plusDays(5));
        token.setFamilyExpiresAt(now.plusDays(5));
        when(repository.findUserIdByTokenHash(sha256(raw))).thenReturn(Optional.of(7L));
        when(users.findByIdForAuthUpdate(7L)).thenReturn(Optional.of(user));
        when(repository.findByTokenHash(sha256(raw))).thenReturn(Optional.of(token));
        return token;
    }

    @Test
    void rotateReturnsUserRevokesOldAndPreservesAbsoluteExpiry() {
        var old = oldToken("raw-token");
        var rotation = service.rotate("raw-token").orElseThrow();
        assertThat(rotation.user()).isEqualTo(user);
        assertThat(rotation.issued().familyId()).isEqualTo(old.getFamilyId());
        assertThat(old.isRevoked()).isTrue();
        assertThat(old.getRotatedAt()).isNotNull();
        var captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getFamilyExpiresAt()).isEqualTo(old.getFamilyExpiresAt());
        assertThat(captor.getValue().getExpiresAt()).isEqualTo(old.getFamilyExpiresAt());
    }

    @Test
    void rotateUnknownToken() {
        when(repository.findUserIdByTokenHash(any())).thenReturn(Optional.empty());
        assertThat(service.rotate("unknown")).isEmpty();
    }

    @Test
    void replayRevokesFamilyWithoutIssuingAnotherToken() {
        var old = oldToken("reused");
        old.setRevoked(true);
        old.setRotatedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        assertThat(service.rotate("reused")).isEmpty();
        verify(repository).revokeFamily(7L, old.getFamilyId());
        verify(audit).recordSystem(eq("REFRESH_TOKEN_REUSE"), eq("USER"), eq(7L), any());
        verify(repository, never()).save(any(RefreshToken.class));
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
