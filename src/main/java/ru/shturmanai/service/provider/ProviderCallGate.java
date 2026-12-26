package ru.shturmanai.service.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import ru.shturmanai.exception.ProviderBudgetException;
import ru.shturmanai.exception.AccountAccessException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;

/** Отправка начинается только после фиксации резерва в независимой транзакции. */
@Component
public class ProviderCallGate {
    private static final Logger log = LoggerFactory.getLogger(ProviderCallGate.class);
    private final ProviderBudgetService budget;
    private final ru.shturmanai.service.OpsRuntimeMetrics metrics;

    static { configureTransport(); }

    // В OpenJDK HttpClient повторяет GET при обрыве соединения по умолчанию.
    // Устанавливается до первой отправки; отдельный тест проверяет физическое число запросов.
    public static void configureTransport() {
        System.setProperty("jdk.httpclient.redirects.retrylimit", "1");
        System.setProperty("jdk.httpclient.disableRetryConnect", "true");
        System.setProperty("jdk.httpclient.enableAllMethodRetry", "false");
    }

    public ProviderCallGate(ProviderBudgetService budget) {this(budget,null);}
    @org.springframework.beans.factory.annotation.Autowired
    public ProviderCallGate(ProviderBudgetService budget,ru.shturmanai.service.OpsRuntimeMetrics metrics) {
        this.budget=budget;this.metrics=metrics;
    }

    public <T> T execute(ProviderOperation operation, Supplier<T> request) {
        return execute(operation, 0, 0, "", "", request);
    }

    public <T> T execute(ProviderOperation operation, int inputBytes, int outputTokens,
                         String model, String endpoint, Supplier<T> request) {
        UUID id;
        try {
            id = budget.begin(operation, ProviderCallContext.capture(), inputBytes, outputTokens, model, endpoint);
        } catch (ProviderBudgetException | AccountAccessException e) {
            if(metrics!=null) metrics.denied(operation);
            throw e;
        } catch (RuntimeException e) {
            if(metrics!=null) metrics.denied(operation);
            log.error("Резервирование внешнего обращения недоступно: {}", e.getClass().getSimpleName());
            throw ProviderBudgetException.unavailable();
        }
        boolean received = false;
        try {
            T result = request.get();
            received = true;
            return result;
        } finally {
            if(metrics!=null) metrics.finished(operation,received);
            try {
                budget.finish(id, received);
            } catch (RuntimeException e) {
                // SENT по-прежнему учитывается. Не повторяем HTTP-запрос из-за ошибки учёта.
                log.error("Не удалось обновить состояние резерва {}: {}", id, e.getClass().getSimpleName());
            }
        }
    }

    public static JdkClientHttpRequestFactory requestFactory(int connectSeconds, int readSeconds) {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(connectSeconds))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(readSeconds));
        return factory;
    }
}
