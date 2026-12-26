package ru.shturmanai.service.provider;

import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;
import ru.shturmanai.config.ExternalIntegrations;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ProviderBudgetException;
import ru.shturmanai.service.SettingsService;

import java.util.Locale;
import java.util.Set;

/** Конфигурация fail-closed. Верхняя оценка обращения не является тарифом, пока OPS не подтвердил источник. */
@Component
public class ProviderBudgetPolicy {
    public static final String PREFIX = "app.provider-budget.";
    private static final long MAX_VALUE = 1_000_000_000_000L;
    private final SettingsService settings;
    private final Environment environment;

    public ProviderBudgetPolicy(SettingsService settings, Environment environment) {
        this.settings = settings;
        this.environment = environment;
    }

    public record Ceiling(long money, long requests) { }
    public record Tariff(long boundKopecks, String reference) { }

    public boolean globallyEnabled() { return ExternalIntegrations.liveAllowed(environment) && "true".equalsIgnoreCase(text("enabled")); }

    public Tariff tariff(ProviderOperation operation, int inputBytes, int outputTokens, String model, String endpoint) {
        String key = "operation." + operation.key() + ".";
        if (!"true".equalsIgnoreCase(text(key + "approved"))) throw ProviderBudgetException.disabled();
        long bound = number(key + "upper-bound-kopecks", true);
        String ref = text(key + "reference");
        if (ref.isBlank() || ref.length() > 500) throw ProviderBudgetException.disabled();
        if (operation == ProviderOperation.AI_COMPLETION) {
            if (inputBytes <= 0 || outputTokens <= 0 || inputBytes > number(key + "max-input-bytes", false)
                    || outputTokens > number(key + "max-output-tokens", false)
                    || !text(key + "approved-model").equals(model)
                    || !text(key + "approved-endpoint").equals(endpoint)) {
                throw ProviderBudgetException.disabled();
            }
        }
        return new Tariff(bound, ref);
    }

    public Ceiling limit(String scope, String period) {
        String key = scope.toLowerCase(Locale.ROOT) + "." + period.toLowerCase(Locale.ROOT) + ".";
        return new Ceiling(number(key + "money-kopecks", true), number(key + "requests", false));
    }

    /** Для бесплатной подтверждённой подписки денежный предел 0 разрешает только нулевую ставку. */
    private long number(String key, boolean allowZero) {
        try {
            String raw = text(key);
            long value = Long.parseLong(raw);
            if (value < (allowZero ? 0 : 1) || value > MAX_VALUE) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException e) { throw ProviderBudgetException.disabled(); }
    }

    private String text(String key) { return settings.getString(PREFIX + key, "").trim(); }

    /** Опасные опечатки в настройках OPS отклоняем, не заменяем их молча дефолтом. */
    public static void validateSetting(String key, String value, String reason) {
        if (!key.startsWith(PREFIX)) return;
        if (reason == null || reason.isBlank() || reason.length() > 500 || value == null) {
            throw new BadRequestException("Для изменения бюджета требуется причина (до 500 символов)");
        }
        String name = key.substring(PREFIX.length());
        String v = value.trim();
        if (name.equals("enabled") || name.matches("operation\\.(ai|dgis-places|dgis-geocoder|weather)\\.approved")) {
            if (!Set.of("true", "false").contains(v.toLowerCase(Locale.ROOT))) throw new BadRequestException("Ожидается true или false");
            return;
        }
        if (name.matches("operation\\.(ai|dgis-places|dgis-geocoder|weather)\\.reference")
                || name.equals("operation.ai.approved-model") || name.equals("operation.ai.approved-endpoint")) {
            if (v.isBlank() || v.length() > 500) throw new BadRequestException("Ожидается непустая строка до 500 символов");
            return;
        }
        boolean money = name.matches("(project|ai|dgis|weather|operation\\.(ai|dgis-places|dgis-geocoder|weather))\\.(day|month)\\.money-kopecks")
                || name.matches("(user\\.day|generation\\.job)\\.money-kopecks")
                || name.matches("operation\\.(ai|dgis-places|dgis-geocoder|weather)\\.upper-bound-kopecks");
        boolean units = name.matches("(project|ai|dgis|weather|operation\\.(ai|dgis-places|dgis-geocoder|weather))\\.(day|month)\\.requests")
                || name.matches("(user\\.day|generation\\.job)\\.requests")
                || name.matches("operation\\.ai\\.(max-input-bytes|max-output-tokens)");
        if (!money && !units) throw new BadRequestException("Неизвестный параметр бюджета внешних сервисов");
        try {
            long n = Long.parseLong(v);
            if (n < (money ? 0 : 1) || n > MAX_VALUE) throw new NumberFormatException();
        } catch (NumberFormatException ex) { throw new BadRequestException("Недопустимый числовой предел бюджета"); }
    }
}
