package ru.shturmanai.service.auth;

import org.springframework.core.env.Environment;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;
import ru.shturmanai.exception.ExternalServiceException;

/** Только TLS с проверкой имени сервера, только при явной настройке SMTP. */
@Component
public class SmtpVerificationMailSender implements VerificationMailSender {
    private final Environment env;
    public SmtpVerificationMailSender(Environment env) { this.env = env; }

    private String config(String key) { return env.getProperty("app.auth.mail." + key, ""); }

    @Override public boolean ready() {
        return ru.shturmanai.config.ExternalIntegrations.liveAllowed(env)
                && env.getProperty("app.auth.mail.enabled", Boolean.class, false)
                && !config("host").isBlank() && !config("username").isBlank()
                && !config("password").isBlank() && !config("from").isBlank()
                && !config("from").contains("\r") && !config("from").contains("\n");
    }

    @Override public void send(String email, String token) {
        sendMessage(email, "Штурман AI: подтверждение электронной почты",
                "Введи этот код в личном кабинете Штурман AI:\n\n" + token
                + "\n\nКод действует 30 минут. Если ты не запрашивал подтверждение, проигнорируй письмо.");
    }

    @Override public void sendPasswordReset(String email, String link) {
        sendMessage(email, "Штурман AI: восстановление пароля",
                "Чтобы задать новый пароль, открой ссылку:\n\n" + link
                + "\n\nСсылка действует 30 минут и используется один раз. Если ты не запрашивал восстановление, проигнорируй письмо.");
    }

    private void sendMessage(String email, String subject, String text) {
        if (!ready()) throw new ExternalServiceException("Почтовый сервис временно недоступен");
        try {
            var sender = new JavaMailSenderImpl();
            sender.setHost(config("host"));
            sender.setPort(env.getProperty("app.auth.mail.port", Integer.class, 587));
            sender.setUsername(config("username"));
            sender.setPassword(config("password"));
            sender.setDefaultEncoding("UTF-8");
            boolean implicitTls = env.getProperty("app.auth.mail.implicit-tls", Boolean.class, false);
            var props = sender.getJavaMailProperties();
            props.setProperty("mail.smtp.auth", "true");
            props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            props.setProperty("mail.smtp.starttls.enable", Boolean.toString(!implicitTls));
            props.setProperty("mail.smtp.starttls.required", Boolean.toString(!implicitTls));
            props.setProperty("mail.smtp.ssl.enable", Boolean.toString(implicitTls));
            props.setProperty("mail.smtp.connectiontimeout", "5000");
            props.setProperty("mail.smtp.timeout", "10000");
            props.setProperty("mail.smtp.writetimeout", "10000");
            props.setProperty("mail.debug", "false");
            var message = new SimpleMailMessage();
            message.setFrom(config("from"));
            message.setTo(email);
            message.setSubject(subject);
            message.setText(text);
            sender.send(message);
        } catch (RuntimeException e) {
            // SMTP мог принять письмо даже при сетевом сбое. Резерв не возвращаем и не повторяем отправку.
            throw new ExternalServiceException("Почтовый сервис временно недоступен. Повтори запрос позже");
        }
    }
}
