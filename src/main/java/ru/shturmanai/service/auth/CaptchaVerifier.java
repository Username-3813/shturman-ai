package ru.shturmanai.service.auth;

public interface CaptchaVerifier {
    boolean ready(CaptchaAction action);
    String siteKey(CaptchaAction action);
    void verify(CaptchaAction action, String token, String ip);
}
