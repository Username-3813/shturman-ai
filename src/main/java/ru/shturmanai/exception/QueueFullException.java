package ru.shturmanai.exception;

/** Перегрузка общей очереди: запрос не принят, квота не списана. */
public class QueueFullException extends RuntimeException {
    private final int retryAfterSeconds;

    public QueueFullException(int retryAfterSeconds) {
        super("Очередь генерации заполнена. Повтори позже");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public int getRetryAfterSeconds() { return retryAfterSeconds; }
}
