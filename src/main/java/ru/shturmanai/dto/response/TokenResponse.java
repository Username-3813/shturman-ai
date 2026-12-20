package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Пара токенов")
public record TokenResponse(

        @Schema(description = "Access-токен для заголовка Authorization")
        String accessToken,

        @Schema(description = "Refresh-токен для обновления пары")
        String refreshToken,

        @Schema(description = "Тип токена", example = "Bearer")
        String tokenType,

        @Schema(description = "Срок жизни access-токена в секундах", example = "1800")
        long expiresIn
) {
}