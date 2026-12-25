package ru.shturmanai.service.quota;

/**
 * Раздельные квоты тарифа Free (ТЗ 5.0, раздел 0.9, НФТ-046, V5-09).
 * Суточные периоды считаются по UTC (НФТ-046); месячные — по календарным
 * месяцам UTC. Резерв путешественника не действует на полные генерации.
 */
public enum QuotaType {

    /** Полная генерация: 2 за сутки, без месячного ограничения. */
    FULL_GENERATION("full-generation-per-day", false, true),

    /** Уникальные принятые полные запуски, независимо от результата. */
    FULL_GENERATION_ATTEMPTS("full-generation-attempts-per-day", false, false),

    /** Частичное перестроение: 5 за сутки и 20 за месяц, резерв 2 за сутки. */
    PARTIAL_REBUILD("partial-rebuild-per-day", "partial-rebuild-per-month", true, true),

    /** AI-чат: 20 за сутки и 150 за месяц, резерв 10 сообщений в день. */
    AI_CHAT("ai-chat-per-day", "ai-chat-per-month", true, true),

    /** Общий чат группы: 50 за сутки на группу, одновременно списывает личную квоту. */
    GROUP_CHAT("group-chat-per-day", false, false),

    /** Поиск мест: 10 за минуту и 100 за сутки. */
    PLACE_SEARCH("place-search-per-day", false, false, "place-search-per-minute"),

    /** Генерация списка вещей: 3 за сутки. */
    PACKING("packing-per-day", false, false),

    /** Погодные советы ИИ: 3 за сутки. */
    WEATHER_ADVICE("weather-advice-per-day", false, false),

    /** Экспорт PDF: 10 за сутки. */
    PDF_EXPORT("pdf-export-per-day", false, false),

    /** Публикация: 5 за месяц (считается успешное размещение). */
    PUBLICATION(null, "publication-per-month", false, false),

    /** Принятая заявка на модерацию, отдельно от успешных публикаций. */
    PUBLICATION_SUBMISSION("publication-submissions-per-day", false, false),

    /** Жалобы на опубликованные маршруты. Повтор той же жалобы не расходует квоту. */
    PUBLICATION_REPORT("publication-reports-per-day", false, false);

    /** Ключ настройки суточного (или единственного) лимита в app.quotas / app_settings. */
    private final String dayKey;

    /** Ключ месячного лимита; null — месячной квоты нет. */
    private final String monthKey;

    /** Ключ минутного лимита; null — минутной квоты нет. */
    private final String minuteKey;

    /** Действует ли резерв путешественника (0.9). */
    private final boolean reserveSupported;

    /** true для операций, доступных в даты активной поездки по резерву. */
    private final boolean travelReserve;

    QuotaType(String dayKey, boolean reserveSupported, boolean travelReserve) {
        this(dayKey, null, reserveSupported, travelReserve, null);
    }

    QuotaType(String dayKey, String monthKey, boolean reserveSupported, boolean travelReserve) {
        this(dayKey, monthKey, reserveSupported, travelReserve, null);
    }

    QuotaType(String dayKey, boolean reserveSupported, boolean travelReserve, String minuteKey) {
        this(dayKey, null, reserveSupported, travelReserve, minuteKey);
    }

    QuotaType(String dayKey, String monthKey, boolean reserveSupported, boolean travelReserve, String minuteKey) {
        this.dayKey = dayKey;
        this.monthKey = monthKey;
        this.reserveSupported = reserveSupported;
        this.travelReserve = travelReserve;
        this.minuteKey = minuteKey;
    }

    public String dayKey() { return dayKey; }

    public String monthKey() { return monthKey; }

    public String minuteKey() { return minuteKey; }

    public boolean hasMonthlyLimit() { return monthKey != null; }

    public boolean hasMinuteLimit() { return minuteKey != null; }

    /** Резерв путешественника: только суточный и не для полных генераций (0.9). */
    public boolean supportsTravelReserve() { return reserveSupported && travelReserve; }

    public boolean reserveSupported() { return reserveSupported; }

    /** Имя метрики счётчика для основного лимита. */
    public String metric() { return name(); }

    /** Имя метрики счётчика для резерва путешественника. */
    public String reserveMetric() { return name() + "_RESERVE"; }

    /** Человекочитаемое название для интерфейса «Мои лимиты». */
    public String label() {
        return switch (this) {
            case FULL_GENERATION -> "Полная генерация";
            case FULL_GENERATION_ATTEMPTS -> "Попытки полной генерации";
            case PARTIAL_REBUILD -> "Частичное перестроение";
            case AI_CHAT -> "AI-чат";
            case GROUP_CHAT -> "Общий чат группы";
            case PLACE_SEARCH -> "Поиск мест";
            case PACKING -> "Генерация списка вещей";
            case WEATHER_ADVICE -> "Погодные советы";
            case PDF_EXPORT -> "Экспорт PDF";
            case PUBLICATION -> "Публикация";
            case PUBLICATION_SUBMISSION -> "Заявка на публикацию";
            case PUBLICATION_REPORT -> "Жалоба на публикацию";
        };
    }
}
