package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Запрос входа")
public record LoginRequest(

        @Schema(description = "Email", example = "user@example.com")
        @NotBlank(message = "не должен быть пустым")
        @Email(message = "должен быть корректным адресом электронной почты")
        @Size(max = 255)
        String email,

        @Schema(description = "Пароль", example = "Secret123!")
        @NotBlank(message = "не должен быть пустым")
        @Size(max = 200, message = "слишком длинный")
        String password
) {
}