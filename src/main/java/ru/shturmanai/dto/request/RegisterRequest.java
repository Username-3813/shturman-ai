package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Запрос регистрации пользователя")
public record RegisterRequest(

        @Schema(description = "Email пользователя", example = "user@example.com")
        @NotBlank(message = "не должен быть пустым")
        @Email(message = "должен быть корректным адресом электронной почты")
        @Size(max = 255, message = "не должен быть длиннее 255 символов")
        String email,

        @Schema(description = "Пароль: минимум 8 символов, хотя бы одна буква и одна цифра", example = "Secret123!")
        @NotBlank(message = "не должен быть пустым")
        @Size(min = 8, max = 72, message = "должен содержать от 8 до 72 символов")
        @Pattern(regexp = "^(?=.*\\p{L})(?=.*\\d).+$",
                message = "должен содержать хотя бы одну букву и одну цифру")
        String password,

        @Schema(description = "Полное имя", example = "Иван Иванов")
        @NotBlank(message = "не должно быть пустым")
        @Size(max = 255, message = "не должно быть длиннее 255 символов")
        String fullName,

        @NotBlank(message = "пройди CAPTCHA")
        @Size(max = 4096)
        String captchaToken
) {
}