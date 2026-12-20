package ru.shturmanai.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Изменение профиля. Все поля необязательные, но хотя бы одно нужно указать")
public record UpdateUserRequest(

        @Schema(description = "Новое имя", example = "Иван Петров")
        @Size(min = 1, max = 255, message = "должно содержать от 1 до 255 символов")
        String fullName,

        @Schema(description = "Текущий пароль. Обязателен при смене пароля", example = "Secret123!")
        String currentPassword,

        @Schema(description = "Новый пароль: минимум 8 символов, хотя бы одна буква и одна цифра",
                example = "NewSecret456!")
        @Size(min = 8, max = 72, message = "должен содержать от 8 до 72 символов")
        @Pattern(regexp = "^(?=.*\\p{L})(?=.*\\d).+$",
                message = "должен содержать хотя бы одну букву и одну цифру")
        String newPassword
) {
}