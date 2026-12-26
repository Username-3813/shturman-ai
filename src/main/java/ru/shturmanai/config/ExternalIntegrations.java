package ru.shturmanai.config;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Первый Staging-контур предназначен для испытаний без обращений к поставщикам.
 * Настройки из БД (в том числе восстановленные) не вправе отменить это ограничение. */
public final class ExternalIntegrations {
    private ExternalIntegrations() {}

    public static boolean liveAllowed(Environment environment) {
        return !environment.acceptsProfiles(Profiles.of("staging"));
    }
}
