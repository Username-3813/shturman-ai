package ru.shturmanai.service.auth;

import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.service.provider.ProviderCallGate;
import tools.jackson.databind.json.JsonMapper;

import java.util.Locale;

/** SmartCaptcha: разные ключи на регистрацию и повторную проверку риска. */
@Component
public class YandexCaptchaVerifier implements CaptchaVerifier {
    private final Environment env;
    private final JsonMapper json;
    private final RestClient client;

    public YandexCaptchaVerifier(Environment env, JsonMapper json) {
        this.env = env;
        this.json = json;
        this.client = RestClient.builder().requestFactory(ProviderCallGate.requestFactory(3, 5)).build();
    }

    private String config(CaptchaAction action, String name) {
        return env.getProperty("app.auth.captcha." + action.key() + "." + name, "").trim();
    }

    @Override public boolean ready(CaptchaAction action) {
        if (!ru.shturmanai.config.ExternalIntegrations.liveAllowed(env)
                || !env.getProperty("app.auth.captcha.enabled", Boolean.class, false)) return false;
        String secret = config(action, "secret"), site = config(action, "site-key"), host = config(action, "host");
        if (secret.isBlank() || site.isBlank() || secret.equals(site) || !host.matches("[A-Za-z0-9.-]+")) return false;
        for (CaptchaAction other : CaptchaAction.values()) {
            if (other == action) continue;
            if (secret.equals(config(other, "secret")) || site.equals(config(other, "site-key"))
                    || site.equals(config(other, "secret")) || secret.equals(config(other, "site-key"))) return false;
        }
        return true;
    }

    @Override public String siteKey(CaptchaAction action) { return ready(action) ? config(action, "site-key") : ""; }

    @Override public void verify(CaptchaAction action, String token, String ip) {
        if (!ready(action)) throw new ExternalServiceException("Проверка CAPTCHA временно недоступна");
        var form = new LinkedMultiValueMap<String,String>();
        form.add("secret", config(action, "secret"));
        form.add("token", token);
        if (!"unknown".equals(ip)) form.add("ip", ip);
        boolean accepted;
        try {
            var response = client.post().uri("https://smartcaptcha.cloud.yandex.ru/validate")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().toEntity(String.class);
            if (response.getStatusCode().value() != 200 || response.getBody() == null) {
                throw new ExternalServiceException("Проверка CAPTCHA временно недоступна");
            }
            accepted = accepted(json, response.getBody(), config(action, "host"));
        } catch (ExternalServiceException e) {
            throw e;
        } catch (RuntimeException e) {
            // Ошибка сети, HTTP или JSON не разрешает регистрацию. Токен и ключ не журналируются.
            throw new ExternalServiceException("Проверка CAPTCHA временно недоступна");
        }
        if (!accepted) throw new BadRequestException("Проверка CAPTCHA не пройдена или устарела");
    }

    static boolean accepted(JsonMapper json, String body, String host) {
        var node = json.readTree(body);
        return "ok".equals(node.path("status").asString(""))
                && host.toLowerCase(Locale.ROOT).equals(node.path("host").asString("").toLowerCase(Locale.ROOT));
    }
}
