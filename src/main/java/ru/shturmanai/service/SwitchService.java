package ru.shturmanai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.shturmanai.entity.ServiceSwitch;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.exception.BusinessRuleException;
import ru.shturmanai.repository.ServiceSwitchRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

/**
 * Аварийные выключатели сервисов (ТЗ 5.0, 12.11 ServiceSwitch, НФТ-049…050).
 * Аварийная блокировка действует немедленно: состояние читается из БД с кешем
 * не дольше 1 секунды, поэтому OPS-переключение останавливает новые платные
 * вызовы в течение секунды даже при нескольких экземплярах приложения.
 * При недоступности учёта состояния (БД) запрещаем расходный вызов (НФТ-048).
 */
@Service
public class SwitchService {

    private static final Logger log = LoggerFactory.getLogger(SwitchService.class);
    private static final Duration CACHE_TTL = Duration.ofSeconds(1);

    private final ServiceSwitchRepository switchRepository;
    private final Map<ServiceSwitch.Service, CachedSwitch> cache = new ConcurrentHashMap<>();

    public SwitchService(ServiceSwitchRepository switchRepository) {
        this.switchRepository = switchRepository;
    }

    /** Включён ли сервис. Неизвестное состояние при ошибке чтения трактуется как выключенный. */
    public boolean isEnabled(ServiceSwitch.Service service) {
        CachedSwitch cached = cache.get(service);
        Instant now = Instant.now();
        if (cached != null && cached.expiresAt.isAfter(now)) {
            return cached.enabled;
        }
        try {
            boolean enabled = switchRepository.findById(service)
                    .map(ServiceSwitch::isEnabled)
                    .orElse(false);
            cache.put(service, new CachedSwitch(enabled, now.plus(CACHE_TTL)));
            return enabled;
        } catch (Exception e) {
            log.error("Не удалось прочитать выключатель {}: блокируем расходный вызов", service, e);
            cache.put(service, new CachedSwitch(false, now.plus(CACHE_TTL)));
            return false;
        }
    }

    /** Проверяет доступность сервиса и бросает понятную ошибку при отключении. */
    public void requireEnabled(ServiceSwitch.Service service) {
        if (!isEnabled(service)) {
            throw disabledError(service);
        }
    }

    /** Исключение для расходного вызова при отключённом сервисе (НФТ-049: 503/422). */
    public RuntimeException disabledError(ServiceSwitch.Service service) {
        return switch (service) {
            case AI -> new ExternalServiceException("AI временно недоступен. Повтори позже");
            case PLACES -> new ExternalServiceException("Поиск мест временно недоступен");
            case GEOCODER -> new ExternalServiceException("Геокодер временно недоступен");
            case REGISTRATION -> new ExternalServiceException("Регистрация временно закрыта");
            case WEATHER -> new ExternalServiceException("Погода временно недоступна");
            case GENERATION, EXPORT_PDF -> new BusinessRuleException(
                    "Функция «" + service.label() + "» временно отключена администратором");
        };
    }

    private record CachedSwitch(boolean enabled, Instant expiresAt) {
    }
}
