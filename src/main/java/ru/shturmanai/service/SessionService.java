package ru.shturmanai.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.RefreshTokenRepository;
import ru.shturmanai.repository.UserRepository;

import java.time.LocalDateTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SessionService {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final RefreshTokenRepository tokens;
    private final AuditService audit;

    public SessionService(JdbcTemplate jdbc, UserRepository users, RefreshTokenRepository tokens, AuditService audit) {
        this.jdbc = jdbc; this.users = users; this.tokens = tokens; this.audit = audit;
    }

    // Only opaque family identifiers and timestamps, no token, IP or raw User-Agent.
    public record SessionInfo(UUID id, Instant createdAt, Instant lastRefreshedAt, Instant expiresAt,
                              Instant absoluteExpiresAt, boolean current) {}

    @Transactional(readOnly = true)
    public List<SessionInfo> list(Long userId, UUID current) {
        return jdbc.query("""
                SELECT f.family_id, min(h.created_at) AS started, f.created_at, f.expires_at, f.family_expires_at
                FROM refresh_tokens f JOIN refresh_tokens h ON h.user_id=f.user_id AND h.family_id=f.family_id
                WHERE f.user_id=? AND f.revoked=false AND f.expires_at>(clock_timestamp() AT TIME ZONE 'UTC')
                GROUP BY f.id,f.family_id,f.created_at,f.expires_at,f.family_expires_at
                ORDER BY f.created_at DESC
                """, (rs, row) -> {
            UUID id = rs.getObject(1, UUID.class);
            return new SessionInfo(id, instant(rs.getObject(2, LocalDateTime.class)),
                    instant(rs.getObject(3, LocalDateTime.class)), instant(rs.getObject(4, LocalDateTime.class)),
                    instant(rs.getObject(5, LocalDateTime.class)), id.equals(current));
        }, userId);
    }

    @Transactional
    public void revoke(Long userId, UUID familyId) {
        users.findByIdForAuthUpdate(userId).orElseThrow(() -> new NotFoundException("Сессия не найдена"));
        // Scoped UPDATE. A foreign, unknown or already revoked family reveals no additional information.
        if (tokens.revokeFamily(userId, familyId) == 0) throw new NotFoundException("Сессия не найдена");
        audit.recordSystem("SESSION_REVOKED", "USER", userId, Map.of("familyRevoked", true));
    }

    /** Keep rotated hashes until absolute expiry, otherwise replay detection would be lost. */
    @Scheduled(initialDelay = 3600000, fixedDelay = 3600000)
    @Transactional
    public void cleanup() {
        jdbc.update("DELETE FROM refresh_tokens WHERE family_expires_at<=(clock_timestamp() AT TIME ZONE 'UTC')");
    }

    private static Instant instant(LocalDateTime value) { return value.toInstant(ZoneOffset.UTC); }
}
