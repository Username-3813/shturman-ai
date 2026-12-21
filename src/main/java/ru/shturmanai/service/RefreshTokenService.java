package ru.shturmanai.service;

import ru.shturmanai.entity.RefreshToken;
import ru.shturmanai.entity.User;
import ru.shturmanai.repository.RefreshTokenRepository;
import ru.shturmanai.repository.UserRepository;
import ru.shturmanai.service.auth.AuthHashes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Ротация сохраняет абсолютный срок семейства. Порядок блокировок: пользователь, затем токен. */
@Service
@Transactional
public class RefreshTokenService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenRepository repository;
    private final UserRepository users;
    private final AuditService audit;
    private final long ttlDays;
    private final long absoluteDays;

    public RefreshTokenService(RefreshTokenRepository repository, UserRepository users, AuditService audit,
                               @Value("${app.jwt.refresh-token-ttl-days}") long ttlDays,
                               @Value("${app.jwt.refresh-token-absolute-days:90}") long absoluteDays) {
        if (ttlDays < 1 || ttlDays > 365 || absoluteDays < 1 || absoluteDays > 365)
            throw new IllegalArgumentException("Недопустимый срок refresh-сессии");
        this.repository = repository;
        this.users = users;
        this.audit = audit;
        this.ttlDays = ttlDays;
        this.absoluteDays = absoluteDays;
    }

    public record IssuedSession(String rawToken, UUID familyId, LocalDateTime expiresAt) {
        @Override public String toString() { return "IssuedSession[credentials=redacted]"; }
    }
    public record Rotation(User user, IssuedSession issued) {}

    /** Новый вход/регистрация: новое независимое семейство. */
    public IssuedSession create(User user) {
        var now = now();
        return issue(user, UUID.randomUUID(), now.plusDays(absoluteDays), now);
    }

    private IssuedSession issue(User user, UUID family, LocalDateTime absoluteExpiry, LocalDateTime now) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        RefreshToken token = new RefreshToken();
        token.setUser(user);
        token.setTokenHash(AuthHashes.token(rawToken));
        token.setFamilyId(family);
        token.setFamilyExpiresAt(absoluteExpiry);
        var sliding = now.plusDays(ttlDays);
        token.setExpiresAt(sliding.isBefore(absoluteExpiry) ? sliding : absoluteExpiry);
        token.setRevoked(false);
        repository.save(token);
        return new IssuedSession(rawToken, family, token.getExpiresAt());
    }

    /** Возвращает empty, чтобы изменения после обнаружения reuse были зафиксированы до HTTP 401. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Optional<Rotation> rotate(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256) return Optional.empty();
        String hash = AuthHashes.token(rawToken);
        var user = lockedUser(hash);
        if (user.isEmpty()) return Optional.empty();
        var token = repository.findByTokenHash(hash).orElse(null);
        if (token == null || !token.getUser().getId().equals(user.get().getId())) return Optional.empty();
        var now = now();
        if (token.isRevoked()) {
            if (token.getRotatedAt() != null && token.getFamilyExpiresAt().isAfter(now)) {
                repository.revokeFamily(user.get().getId(), token.getFamilyId());
                audit.recordSystem("REFRESH_TOKEN_REUSE", "USER", user.get().getId(), Map.of("familyRevoked", true));
            }
            return Optional.empty();
        }
        if (!token.getExpiresAt().isAfter(now) || !token.getFamilyExpiresAt().isAfter(now)) return Optional.empty();
        token.setRevoked(true);
        token.setRotatedAt(now);
        repository.flush(); // unique active token per family: persist revocation before INSERT
        // Новый токен выдаётся строго в том же семействе с прежним абсолютным сроком.
        return Optional.of(new Rotation(user.get(), issue(user.get(), token.getFamilyId(), token.getFamilyExpiresAt(), now)));
    }

    /** Выход отзывает текущее семейство, включая токен, полученный в результате ротации. */
    public void revoke(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256) return;
        String hash = AuthHashes.token(rawToken);
        var user = lockedUser(hash);
        if (user.isEmpty()) return;
        repository.findByTokenHash(hash).filter(t -> t.getUser().getId().equals(user.get().getId()))
                .ifPresent(t -> repository.revokeFamily(user.get().getId(), t.getFamilyId()));
    }

    private Optional<User> lockedUser(String hash) {
        return repository.findUserIdByTokenHash(hash).flatMap(users::findByIdForAuthUpdate);
    }

    /** Вызывается после блокировки пользователя при смене пароля или выходе со всех устройств. */
    public void revokeAllForUser(Long userId) { repository.revokeAllByUserId(userId); }

    private LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
}
