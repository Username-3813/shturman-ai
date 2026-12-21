package ru.shturmanai.dto.response;

import ru.shturmanai.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Данные пользователя")
public record UserResponse(

        @Schema(description = "Идентификатор", example = "1")
        Long id,

        @Schema(description = "Email", example = "user@example.com")
        String email,

        @Schema(description = "Полное имя", example = "Иван Иванов")
        String fullName,

        @Schema(description = "Роль", example = "USER")
        String role,
        boolean emailVerified
) {
    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getFullName(), user.getRole().name(), user.getEmailVerifiedAt() != null);
    }
}