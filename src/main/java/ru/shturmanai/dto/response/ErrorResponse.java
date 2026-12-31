package ru.shturmanai.dto.response;

import java.time.Instant;
import java.util.List;

public record ErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path,
        List<FieldErrorDetail> details,
        String code
) {
    public ErrorResponse(Instant timestamp, int status, String error, String message, String path,
                         List<FieldErrorDetail> details) {
        this(timestamp, status, error, message, path, details, defaultCode(status,details));
    }

    private static String defaultCode(int status,List<FieldErrorDetail> details) {
        return switch(status) {
            case 400 -> details!=null && !details.isEmpty()?"VALIDATION_ERROR":"BAD_REQUEST";
            case 401 -> "AUTH_REQUIRED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 422 -> "BUSINESS_RULE_VIOLATION";
            case 429 -> "RATE_LIMITED";
            case 500 -> "INTERNAL_ERROR";
            case 503 -> "EXTERNAL_SERVICE_UNAVAILABLE";
            default -> "HTTP_"+status;
        };
    }

    public record FieldErrorDetail(String field, String message) {
    }
}