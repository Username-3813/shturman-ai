package ru.shturmanai.service.provider;

import org.springframework.security.core.context.SecurityContextHolder;
import ru.shturmanai.security.AuthUser;

import java.util.function.Supplier;

/** Явный контекст расходов для worker и асинхронных обращений. Не наследуется неявно между потоками. */
public record ProviderCallContext(Long userId, Long jobId,Integer claimAttempt) {
    public ProviderCallContext(Long userId,Long jobId){this(userId,jobId,null);}
    private static final ThreadLocal<ProviderCallContext> CURRENT = new ThreadLocal<>();

    public static ProviderCallContext capture() {
        ProviderCallContext current = CURRENT.get();
        if (current != null) return current;
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated() && authentication.getPrincipal() instanceof AuthUser user) {
            return new ProviderCallContext(user.id(), null);
        }
        return new ProviderCallContext(null, null);
    }

    public <T> T call(Supplier<T> operation) {
        ProviderCallContext previous = CURRENT.get();
        CURRENT.set(this);
        try { return operation.get(); }
        finally { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); }
    }

    public void run(Runnable operation) { call(() -> { operation.run(); return null; }); }
}
