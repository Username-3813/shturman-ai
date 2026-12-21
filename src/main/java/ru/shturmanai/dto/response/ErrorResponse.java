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
        this(timestamp, status, error, message, path, details, null);
    }

    public record FieldErrorDetail(String field, String message) {
    }
}