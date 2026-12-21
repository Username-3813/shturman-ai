package ru.shturmanai;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ShturmanAiApplicationTests {
    @Test
    void contextLoads(@TempDir Path exports) throws Exception {
        // Отдельная временная БД. Spring закрывается до остановки PostgreSQL.
        try (var db = EmbeddedPostgres.builder().start();
             var context = SpringApplication.run(ShturmanAiApplication.class,
                     "--spring.profiles.active=test",
                     "--server.address=127.0.0.1",
                     "--server.port=0",
                     "--spring.datasource.url=jdbc:postgresql://127.0.0.1:" + db.getPort() + "/postgres",
                     "--spring.datasource.username=postgres",
                     "--spring.datasource.password=",
                     "--spring.flyway.enabled=true",
                     "--spring.flyway.url=jdbc:postgresql://127.0.0.1:" + db.getPort() + "/postgres",
                     "--spring.flyway.user=postgres",
                     "--spring.flyway.password=",
                     "--spring.jpa.hibernate.ddl-auto=validate",
                     "--app.public-base-url=http://127.0.0.1",
                     "--app.jwt.secret=" + UUID.randomUUID() + UUID.randomUUID(),
                     "--app.jwt.access-token-ttl-minutes=30",
                     "--app.jwt.refresh-token-ttl-days=7",
                     "--app.geocoder.dgis-api-key=disabled",
                     "--app.map.key=",
                     "--app.geocoder.connect-timeout-seconds=3",
                     "--app.geocoder.read-timeout-seconds=5",
                     "--app.weather.connect-timeout-seconds=3",
                     "--app.weather.read-timeout-seconds=5",
                     "--app.ai.base-url=http://127.0.0.1:1/v1",
                     "--app.ai.api-key=disabled",
                     "--app.ai.model=disabled",
                     "--app.ai.temperature=0.2",
                     "--app.ai.max-tokens=2048",
                     "--app.provider-budget.enabled=false",
                     "--app.ai.connect-timeout-seconds=3",
                     "--app.ai.read-timeout-seconds=5",
                     "--app.ai.job-timeout-seconds=120",
                     "--app.ai.chat-timeout-seconds=30",
                     "--app.export.dir=" + exports.toAbsolutePath());
             var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            String base = "http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port");
            var ping = get(client, base + "/api/ping");
            assertThat(ping.statusCode()).isEqualTo(200);
            var body = context.getBean(JsonMapper.class).readTree(ping.body());
            assertThat(body.path("status").asText("")).isEqualTo("ok");
            assertThat(body.path("database").asText("")).isEqualTo("up");
            assertThat(get(client, base + "/api/v1/users/me").statusCode()).isEqualTo(401);
            assertThat(get(client, base + "/api/v1/auth/risk/config").statusCode()).isEqualTo(401);
            var config = get(client, base + "/api/v1/auth/registration-config");
            assertThat(config.statusCode()).isEqualTo(200);
            assertThat(context.getBean(JsonMapper.class).readTree(config.body())
                    .path("registrationEnabled").asBoolean()).isFalse();
        }
    }

    private HttpResponse<String> get(HttpClient client, String url) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
