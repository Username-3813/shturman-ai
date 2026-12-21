package ru.shturmanai.service.auth;

public enum CaptchaAction {
    REGISTER("registration"), RISK_CHECK("risk"), PASSWORD_RESET("reset");

    private final String key;
    CaptchaAction(String key) { this.key = key; }
    public String key() { return key; }
}
