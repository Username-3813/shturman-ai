package ru.shturmanai.exception;

import ru.shturmanai.dto.response.ErrorResponse;
import ru.shturmanai.dto.response.ErrorResponse.FieldErrorDetail;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex,
                                                          HttpServletRequest request) {
        List<FieldErrorDetail> details = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> new FieldErrorDetail(e.getField(), e.getDefaultMessage()))
                .toList();
        return build(HttpStatus.BAD_REQUEST, "Некорректные данные запроса", request, details);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraint(ConstraintViolationException ex,
                                                          HttpServletRequest request) {
        List<FieldErrorDetail> details = ex.getConstraintViolations().stream()
                .map(v -> new FieldErrorDetail(v.getPropertyPath().toString(), v.getMessage()))
                .toList();
        return build(HttpStatus.BAD_REQUEST, "Некорректные данные запроса", request, details);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException ex,
                                                           HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "Тело запроса не удалось прочитать", request, List.of());
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleParameterType(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex,HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST,"Некорректный параметр: "+ex.getName(),request,List.of());
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ErrorResponse> handleBadRequest(BadRequestException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ErrorResponse> handleUnauthorized(UnauthorizedException ex, HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<ErrorResponse> handleForbidden(ForbiddenException ex, HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(NotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ErrorResponse> handleConflict(ConflictException ex, HttpServletRequest request) {
        if(ex.getMessage()!=null && ex.getMessage().startsWith("GENERATION_IN_PROGRESS:"))
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(codedError(HttpStatus.CONFLICT,"GENERATION_IN_PROGRESS",ex.getMessage(),request));
        return build(HttpStatus.CONFLICT, ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLock(ObjectOptimisticLockingFailureException ex,
                                                              HttpServletRequest request) {
        return build(HttpStatus.CONFLICT,
                "Данные уже изменены другим запросом. Обнови страницу и повтори действие", request, List.of());
    }

    @ExceptionHandler(QueueFullException.class)
    public ResponseEntity<ErrorResponse> handleQueueFull(QueueFullException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(codedError(HttpStatus.SERVICE_UNAVAILABLE, "QUEUE_FULL", ex.getMessage(), request));
    }

    @ExceptionHandler(IdempotencyException.class)
    public ResponseEntity<ErrorResponse> handleIdempotency(IdempotencyException ex, HttpServletRequest request) {
        return ResponseEntity.status(ex.getStatus())
                .body(codedError(ex.getStatus(), ex.getCode(), ex.getMessage(), request));
    }

    private ErrorResponse codedError(HttpStatus status, String code, String message, HttpServletRequest request) {
        return new ErrorResponse(Instant.now(), status.value(), status.getReasonPhrase(), message,
                request.getRequestURI(), List.of(), code);
    }

    @ExceptionHandler(BusinessRuleException.class)
    public ResponseEntity<ErrorResponse> handleBusinessRule(BusinessRuleException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_CONTENT, ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(AccountAccessException.class)
    public ResponseEntity<ErrorResponse> handleAccountAccess(AccountAccessException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(codedError(HttpStatus.FORBIDDEN, ex.getCode(), ex.getMessage(), request));
    }

    @ExceptionHandler(ProviderBudgetException.class)
    public ResponseEntity<ErrorResponse> handleProviderBudget(ProviderBudgetException ex, HttpServletRequest request) {
        HttpStatus status = ex.getRetryAfterSeconds() == null ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.TOO_MANY_REQUESTS;
        var response = ResponseEntity.status(status);
        if (ex.getRetryAfterSeconds() != null) response.header("Retry-After", ex.getRetryAfterSeconds().toString());
        return response.body(codedError(status, ex.getCode(), ex.getMessage(), request));
    }

    @ExceptionHandler(ExternalServiceException.class)
    public ResponseEntity<ErrorResponse> handleExternalService(ExternalServiceException ex,
                                                               HttpServletRequest request) {
        log.warn("Внешний сервис недоступен");
        return build(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ru.shturmanai.exception.QuotaExceededException.class)
    public ResponseEntity<ErrorResponse> handleQuota(ru.shturmanai.exception.QuotaExceededException ex,
                                                     HttpServletRequest request) {
        long retryAfter = Math.max(1, (ex.getResetAtUtc().toEpochMilli()
                - System.currentTimeMillis() + 999) / 1000);
        ErrorResponse body = codedError(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED",ex.getMessage(),request);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(retryAfter))
                .body(body);
    }

    @ExceptionHandler(ru.shturmanai.exception.RouteChangedException.class)
    public ResponseEntity<ErrorResponse> handleRouteChanged(ru.shturmanai.exception.RouteChangedException ex,
                                                            HttpServletRequest request) {
        String code=ex.getMessage()!=null&&ex.getMessage().startsWith("WEATHER_PREVIEW_EXPIRED:")?"WEATHER_PREVIEW_EXPIRED":"ROUTE_CHANGED";
        return ResponseEntity.status(HttpStatus.CONFLICT).body(codedError(HttpStatus.CONFLICT,code,ex.getMessage(),request));
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ErrorResponse> handleTooManyRequests(TooManyRequestsException ex,
                                                            HttpServletRequest request) {
        ErrorResponse body = build(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), request, List.of()).getBody();
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleOther(Exception ex, HttpServletRequest request) throws Exception {
        if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) {
            throw ex;
        }
        if (ex instanceof org.springframework.web.ErrorResponse springError) {
            HttpStatus status = HttpStatus.valueOf(springError.getStatusCode().value());
            return build(status, "Запрос не может быть выполнен: " + status.getReasonPhrase(), request, List.of());
        }
        log.error("Необработанная ошибка HTTP: {}", ex.getClass().getSimpleName());
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "Внутренняя ошибка сервера", request, List.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrity(DataIntegrityViolationException ex,
                                                            HttpServletRequest request) {
        log.warn("Нарушение ограничения базы данных");
        return build(HttpStatus.CONFLICT,
                "Данные конфликтуют с уже существующими. Обнови страницу и повтори действие", request, List.of());
    }

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String message,
                                                HttpServletRequest request, List<FieldErrorDetail> details) {
        if (status.is4xxClientError()) {
            log.warn("HTTP-запрос отклонён: {}", status.value());
        }
        ErrorResponse body = new ErrorResponse(
                Instant.now(),
                status.value(),
                status.getReasonPhrase(),
                message,
                request.getRequestURI(),
                details);
        return ResponseEntity.status(status).body(body);
    }
}