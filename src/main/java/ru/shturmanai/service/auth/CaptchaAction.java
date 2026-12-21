package ru.shturmanai.service.auth;

public enum CaptchaAction {
    REGISTER("registration"), RISK_CHECK("risk");

    private final String key;
    CaptchaAction(String key) { this.key = key; }
    public String key() { return key; }
}
