package ru.shturmanai.security;

import jakarta.servlet.http.HttpServletRequest;

public record AuthUser(Long id, String email, String role, long authVersion, java.util.UUID familyId) {

    /** Текущий аутентифицированный пользователь из SecurityContext; null без авторизации. */
    public static AuthUser from(HttpServletRequest request) {
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthUser user) {
            return user;
        }
        return null;
    }
}
