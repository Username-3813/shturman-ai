package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Запрос с refresh-токеном")
public record RefreshTokenRequest(

        @Schema(description = "Refresh-токен, полученный при входе")
        @NotBlank(message = "не должен быть пустым")
        @jakarta.validation.constraints.Size(max = 256)
        String refreshToken
) {
}