package ru.shturmanai.controller;

import ru.shturmanai.dto.request.UpdateUserRequest;
import ru.shturmanai.dto.response.UserResponse;
import ru.shturmanai.security.AuthUser;
import ru.shturmanai.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "User", description = "Профиль текущего пользователя")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    @Operation(summary = "Данные текущего пользователя")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Данные пользователя"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен access-токен")
    })
    public ResponseEntity<UserResponse> me(@Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser) {
        return ResponseEntity.ok(UserResponse.from(userService.getById(authUser.id())));
    }

    @PatchMapping("/me")
    @Operation(summary = "Изменение профиля",
            description = "Меняет имя и пароль. Для смены пароля нужен текущий пароль")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Профиль обновлен"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные или неверный текущий пароль"),
            @ApiResponse(responseCode = "401", description = "Нет или недействителен access-токен")
    })
    public ResponseEntity<UserResponse> update(@Parameter(hidden = true) @AuthenticationPrincipal AuthUser authUser,
                                               @Valid @RequestBody UpdateUserRequest request) {
        return ResponseEntity.ok(UserResponse.from(userService.update(authUser.id(), request)));
    }
}