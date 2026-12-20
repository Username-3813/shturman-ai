package ru.shturmanai.dto.response;

import ru.shturmanai.entity.ChatMessage;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

@Schema(description = "Сообщение чата")
public record ChatMessageResponse(
        Long id,
        Long tripId,
        Long dayPlanId,
        @Schema(description = "USER, AI или SYSTEM") String senderType,
        String content,
        @Schema(description = "Дополнительные данные, например измененные точки") Map<String, Object> metadata,
        Instant createdAt
) {
    public static ChatMessageResponse from(ChatMessage message, Map<String, Object> metadata) {
        return new ChatMessageResponse(
                message.getId(),
                message.getTripId(),
                message.getDayPlanId(),
                message.getSenderType().name(),
                message.getContent(),
                metadata,
                message.getCreatedAt().toInstant(ZoneOffset.UTC));
    }
}