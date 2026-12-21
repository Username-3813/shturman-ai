package ru.shturmanai.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Access-токен; refresh выдаётся исключительно в HttpOnly cookie")
public record TokenResponse(

        @Schema(description = "Access-токен для заголовка Authorization")
        String accessToken,

        @Schema(description = "Тип токена", example = "Bearer")
        String tokenType,

        @Schema(description = "Срок жизни access-токена в секундах", example = "900")
        long expiresIn
) {
}