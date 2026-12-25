package ru.shturmanai.exception;

import ru.shturmanai.service.quota.QuotaType;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Исчерпана раздельная квота пользователя или группы (ТЗ 5.0, 0.9, НФТ-046).
 * Отображается в каталоге ошибок как RATE_LIMITED (HTTP 429) со временем
 * восстановления в местном времени пользователя.
 */
public class QuotaExceededException extends RuntimeException {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final QuotaType type;
    private final Instant resetAtUtc;
    private final boolean reserveAllowed;

    public QuotaExceededException(QuotaType type, Instant resetAtUtc, boolean reserveAllowed) {
        super(buildMessage(type, resetAtUtc, reserveAllowed));
        this.type = type;
        this.resetAtUtc = resetAtUtc;
        this.reserveAllowed = reserveAllowed;
    }

    private static String buildMessage(QuotaType type, Instant resetAtUtc, boolean reserveAllowed) {
        String reset = HH_MM.format(resetAtUtc.atZone(ZoneOffset.UTC));
        String base = switch (type) {
            case FULL_GENERATION -> "Дневной лимит полных генераций исчерпан. Восстановление в " + reset + " UTC";
            case FULL_GENERATION_ATTEMPTS -> "Дневной лимит попыток полной генерации исчерпан. Восстановление в " + reset + " UTC";
            case PARTIAL_REBUILD -> (reserveAllowed
                    ? "Лимит частичных перестроений и резерв исчерпаны. Восстановление: "
                    : "Лимит частичных перестроений исчерпан. Восстановление: ")
                    + resetAtUtc.atZone(ZoneOffset.UTC).toLocalDate() + " " + reset + " UTC";
            case AI_CHAT -> reserveAllowed
                    ? "Лимит сообщений AI-чата и резерв исчерпаны. Восстановление в " + reset + " UTC"
                    : "Дневной лимит сообщений AI-чата исчерпан. Восстановление в " + reset + " UTC";
            case GROUP_CHAT -> "Дневной лимит общего чата группы исчерпан. Восстановление в " + reset + " UTC";
            case PLACE_SEARCH -> "Лимит поиска мест исчерпан. Восстановление в " + reset + " UTC";
            case PACKING -> "Дневной лимит генерации списка вещей исчерпан. Восстановление в " + reset + " UTC";
            case WEATHER_ADVICE -> "Дневной лимит погодных советов исчерпан. Восстановление в " + reset + " UTC";
            case PDF_EXPORT -> "Дневной лимит экспорта PDF исчерпан. Восстановление в " + reset + " UTC";
            case PUBLICATION -> "Месячный лимит публикаций исчерпан. Восстановление: " + resetAtUtc.atZone(ZoneOffset.UTC).toLocalDate();
            case PUBLICATION_SUBMISSION -> "Дневной лимит заявок на публикацию исчерпан";
            case PUBLICATION_REPORT -> "Дневной лимит жалоб на публикации исчерпан";
        };
        return base;
    }

    public QuotaType getType() { return type; }

    public Instant getResetAtUtc() { return resetAtUtc; }

    /** true, если операция входит в резерв путешественника, но резерв тоже исчерпан. */
    public boolean isReserveAllowed() { return reserveAllowed; }
}
