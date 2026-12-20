package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Ссылка для просмотра маршрута гостем")
public record ShareLinkResponse(
        @Schema(description = "Номер ссылки, нужен для отзыва") Long id,
        String token,
        @Schema(description = "Адрес публичной страницы просмотра") String url,
        @Schema(example = "VIEW") String permission,
        @Schema(description = "Срок действия, UTC. null означает бессрочно") Instant expiresAt
) {
}