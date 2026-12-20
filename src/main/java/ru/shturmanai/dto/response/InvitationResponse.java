package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.shturmanai.service.TripAccessService;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Schema(description = "Приглашение в совместную поездку (0.7)")
public record InvitationResponse(
        Long invitationId,
        Long tripId,
        @Schema(description = "Одноразовый токен; показывается только при создании") String token,
        @Schema(description = "STATUS: PENDING, USED, REVOKED, EXPIRED") String status,
        Instant expiresAt,
        Instant createdAt
) {
    public static InvitationResponse from(TripAccessService.CreatedInvitation created) {
        return new InvitationResponse(
                created.invitationId(),
                null,
                created.token(),
                "PENDING",
                created.expiresAt().toInstant(ZoneOffset.UTC),
                Instant.now());
    }

    public static InvitationResponse from(ru.shturmanai.entity.Invitation invitation) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String status;
        if (invitation.getUsedAt() != null) status = "USED";
        else if (invitation.getRevokedAt() != null) status = "REVOKED";
        else if (invitation.getExpiresAt().isBefore(now)) status = "EXPIRED";
        else status = "PENDING";
        return new InvitationResponse(
                invitation.getId(),
                invitation.getTripId(),
                null,
                status,
                invitation.getExpiresAt().toInstant(ZoneOffset.UTC),
                invitation.getCreatedAt().toInstant(ZoneOffset.UTC));
    }
}
