package ru.shturmanai.service;

import ru.shturmanai.dto.request.UpdateUserRequest;
import ru.shturmanai.entity.User;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.NotFoundException;
import ru.shturmanai.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;

    public UserService(UserRepository userRepository,
                    PasswordEncoder passwordEncoder,
                    RefreshTokenService refreshTokenService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokenService = refreshTokenService;
    }

    @Transactional(readOnly = true)
    public User getById(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Пользователь не найден"));
    }

    @Transactional
    public User update(Long userId, UpdateUserRequest request) {
        if (request.fullName() == null && request.newPassword() == null) {
            throw new BadRequestException("Укажи хотя бы одно поле для изменения");
        }

        User user = userRepository.findByIdForAuthUpdate(userId)
                .orElseThrow(() -> new NotFoundException("Пользователь не найден"));

        if (request.fullName() != null) {
            String fullName = request.fullName().trim();
            if (fullName.isEmpty()) {
                throw new BadRequestException("Имя не должно быть пустым");
            }
            user.setFullName(fullName);
        }

        if (request.newPassword() != null) {
            if (request.currentPassword() == null || request.currentPassword().isBlank()) {
                throw new BadRequestException("Для смены пароля нужно указать текущий пароль");
            }
            if (request.currentPassword().getBytes(StandardCharsets.UTF_8).length > 72
                    || !passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
                throw new BadRequestException("Текущий пароль указан неверно");
            }
            if (request.newPassword().getBytes(StandardCharsets.UTF_8).length > 72) {
                throw new BadRequestException("Пароль не должен быть длиннее 72 байт");
            }
            user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
            user.invalidateSessions();
            refreshTokenService.revokeAllForUser(user.getId());
        }

        return userRepository.save(user);
    }
}