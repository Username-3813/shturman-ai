package ru.shturmanai.service.auth;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import ru.shturmanai.exception.ExternalServiceException;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class StagingMailIsolationTest {
    @Test
    void stagingCannotSendMailEvenWithCompleteConfiguration() {
        var env = new StandardEnvironment();
        env.setActiveProfiles("staging");
        env.getPropertySources().addFirst(new MapPropertySource("test",Map.of(
                "app.auth.mail.enabled",true,"app.auth.mail.host","127.0.0.1",
                "app.auth.mail.username","test","app.auth.mail.password","private",
                "app.auth.mail.from","test@example.invalid")));
        var sender = new SmtpVerificationMailSender(env);
        assertFalse(sender.ready());
        assertThrows(ExternalServiceException.class,()->sender.send("recipient@example.invalid","test"));
        assertThrows(ExternalServiceException.class,()->sender.sendPasswordReset("recipient@example.invalid","test"));
    }
}
