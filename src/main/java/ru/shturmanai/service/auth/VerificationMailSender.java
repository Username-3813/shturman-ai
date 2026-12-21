package ru.shturmanai.service.auth;

public interface VerificationMailSender {
    boolean ready();
    void send(String email, String token);
    void sendPasswordReset(String email, String link);
}
