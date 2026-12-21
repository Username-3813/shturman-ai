package ru.shturmanai.exception;

/** Отказ до обращения к провайдеру. Не содержит тарифов, ключей или текста запроса. */
public class ProviderBudgetException extends ExternalServiceException {
    private final String code;
    private final Long retryAfterSeconds;

    public ProviderBudgetException(String code, String message, Long retryAfterSeconds) {
        super(message);
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public String getCode() { return code; }
    public Long getRetryAfterSeconds() { return retryAfterSeconds; }

    public static ProviderBudgetException disabled() {
        return new ProviderBudgetException("PROVIDER_BUDGET_DISABLED", "Внешний сервис временно недоступен: не настроен разрешённый бюджет", null);
    }

    public static ProviderBudgetException unavailable() {
        return new ProviderBudgetException("PROVIDER_ACCOUNTING_UNAVAILABLE", "Учёт расходов внешних сервисов временно недоступен", null);
    }
}
