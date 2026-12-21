package ru.shturmanai.exception;

/** Ограничение относится к расходным операциям, а не к чтению сохранённых поездок. */
public class AccountAccessException extends ExternalServiceException {
    private final String code;

    public AccountAccessException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() { return code; }
}
