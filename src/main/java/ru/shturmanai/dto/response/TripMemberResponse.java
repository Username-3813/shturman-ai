package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.shturmanai.entity.TripMember;
import ru.shturmanai.repository.UserRepository;

import java.time.Instant;
import java.time.ZoneOffset;

@Schema(description = "Участник поездки (0.7)")
public record TripMemberResponse(
        Long tripId,
        Long userId,
        String role,
        String displayName,
        Instant joinedAt
) {
    public static TripMemberResponse from(TripMember member, UserRepository userRepository) {
        String name = userRepository.findById(member.getUserId())
                .map(u -> u.getFullName())
                .orElse("Участник");
        return new TripMemberResponse(
                member.getTripId(),
                member.getUserId(),
                member.getRole().name(),
                name,
                member.getCreatedAt().toInstant(ZoneOffset.UTC));
    }

    public static TripMemberResponse of(Long tripId, Long userId,
                                        ru.shturmanai.entity.TripMemberRole role, String displayName) {
        return new TripMemberResponse(tripId, userId, role.name(), displayName, Instant.now());
    }
}
