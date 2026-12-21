package ru.shturmanai.repository;

import ru.shturmanai.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;
import java.time.LocalDateTime;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Query("select t.user.id from RefreshToken t where t.tokenHash=:hash")
    Optional<Long> findUserIdByTokenHash(@Param("hash") String hash);

    boolean existsByUser_IdAndFamilyIdAndRevokedFalseAndExpiresAtAfter(Long userId, UUID familyId, LocalDateTime now);

    @Modifying
    @Query("update RefreshToken t set t.revoked=true where t.user.id=:userId and t.familyId=:familyId and t.revoked=false")
    int revokeFamily(@Param("userId") Long userId, @Param("familyId") UUID familyId);

    @Modifying
    @Query("update RefreshToken t set t.revoked = true where t.user.id = :userId and t.revoked = false")
    int revokeAllByUserId(@Param("userId") Long userId);
}