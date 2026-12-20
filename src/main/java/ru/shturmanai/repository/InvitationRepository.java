package ru.shturmanai.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.shturmanai.entity.Invitation;

import java.util.List;
import java.util.Optional;

public interface InvitationRepository extends JpaRepository<Invitation, Long> {

    Optional<Invitation> findByTokenHash(String tokenHash);

    List<Invitation> findByTripIdOrderByCreatedAtDesc(Long tripId);

    /**
     * Атомарный расход приглашения (V5-07): успех один. Проверяет срок, отзыв
     * и однократность одним UPDATE. Возвращает 1, если приглашение расходовано.
     */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = """
            UPDATE invitations
            SET used_at = :now, used_by = :userId
            WHERE token_hash = :tokenHash
              AND used_at IS NULL AND revoked_at IS NULL AND expires_at > :now
            """, nativeQuery = true)
    int consume(@org.springframework.data.repository.query.Param("tokenHash") String tokenHash,
                @org.springframework.data.repository.query.Param("userId") Long userId,
                @org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);
}
