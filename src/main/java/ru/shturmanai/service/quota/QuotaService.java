package ru.shturmanai.service.quota;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.entity.UsageCounter;
import ru.shturmanai.exception.QuotaExceededException;
import ru.shturmanai.repository.UsageCounterRepository;
import ru.shturmanai.service.SettingsService;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Раздельные квоты тарифа Free (ТЗ 5.0, раздел 0.9, НФТ-046…048, V5-09).
 *
 * Правила:
 * <ul>
 *   <li>суточные периоды — по UTC, с 00:00 UTC (НФТ-046); сброс показывается
 *       в местном времени пользователю;</li>
 *   <li>резерв путешественника: в даты одной активной поездки на аккаунт
 *       дополнительно 10 сообщений и 2 частичных перестроения в день после
 *       исчерпания основной квоты (0.9); на полные генерации резерв не
 *       действует; смена дат или переключение поездки резерв не восстанавливает;</li>
 *   <li>потребление атомарное: UPDATE с условием лимита в одной строке БД,
 *       поэтому параллельные запросы не списывают больше остатка (НФТ-048,
 *       КА-034, КА-038);</li>
 *   <li>предупреждения при достижении 80% и 100% лимита возвращаются ответом
 *       операции; уведомления о восстановлении показывает следующий запрос.</li>
 * </ul>
 */
@Service
public class QuotaService {

    private static final Logger log = LoggerFactory.getLogger(QuotaService.class);
    private static final DateTimeFormatter MINUTE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final int WARNING_THRESHOLD_PERCENT = 80;

    private final UsageCounterRepository counterRepository;
    private final SettingsService settingsService;

    public QuotaService(UsageCounterRepository counterRepository, SettingsService settingsService) {
        this.counterRepository = counterRepository;
        this.settingsService = settingsService;
    }

    /** Результат потребления квоты: предупреждения для интерфейса (0.9). */
    public record ConsumeResult(QuotaType type, List<String> warnings) {

        public static ConsumeResult empty() {
            return new ConsumeResult(null, List.of());
        }
    }

    // ------------------------------------------------------------------
    // Базовое потребление
    // ------------------------------------------------------------------

    /** Уникальная принятая задача: техническая попытка + место результата в одной транзакции. */
    @Transactional(propagation = Propagation.MANDATORY)
    public LocalDate reserveFullGeneration(Long userId) {
        LocalDate day = LocalDate.now(ZoneOffset.UTC);
        QuotaType attempts = QuotaType.FULL_GENERATION_ATTEMPTS;
        QuotaType result = QuotaType.FULL_GENERATION;
        int attemptLimit = generationLimit(attempts);
        int resultLimit = generationLimit(result);
        if (counterRepository.tryConsumeNative("USER", userId, "DAY", day, attempts.metric(), 1, attemptLimit) == 0) {
            throw new QuotaExceededException(attempts, day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC), false);
        }
        if (counterRepository.tryConsumeNative("USER", userId, "DAY", day, result.metric(), 1, resultLimit) == 0) {
            // Отказ при приёме откатывает и попытку, и запись идемпотентности.
            throw new QuotaExceededException(result, day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC), false);
        }
        return day;
    }

    private int generationLimit(QuotaType type) {
        try {
            int value = Integer.parseInt(settingsService.getString("app.quotas." + type.dayKey(),
                    Integer.toString(defaultOf("app.quotas." + type.dayKey()))).trim());
            if (value <= 0 || value > 10000) throw new NumberFormatException();
            return value;
        } catch (RuntimeException e) {
            throw new ru.shturmanai.exception.ExternalServiceException("Не настроены допустимые лимиты полной генерации");
        }
    }

    /** Возврат только результата; техническая попытка и расходы поставщиков сохраняются. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseFullGeneration(Long userId, LocalDate day) {
        if (day == null) return;
        if (counterRepository.releaseFullGeneration(userId, day) != 1) {
            throw new IllegalStateException("Не найден резерв полной генерации");
        }
    }

    /** Вызов только в транзакции успешного применения маршрута под блокировкой задачи. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void completeFullGeneration(Long userId, LocalDate day) {
        if (day == null) return; // незарезервированные исторические задачи
        if (counterRepository.tryConsumeNative("USER", userId, "DAY", day, "FULL_GENERATION_RESULTS", 1, Integer.MAX_VALUE) != 1)
            throw new IllegalStateException("Не удалось зафиксировать результат генерации");
    }

    /** Раздельная сводка сегодняшнего периода принятия. */
    public record GenerationState(int attemptsUsed, int attemptsLimit, int resultsApplied, int activeReservations,
                                  int occupiedResultSlots, int resultLimit, int legacyOccupiedSlots) {}

    public GenerationState generationState(Long userId) {
        var day = LocalDate.now(ZoneOffset.UTC);
        int attempts = counterRepository.valueOf("USER", userId, "DAY", day, "FULL_GENERATION_ATTEMPTS");
        int results = counterRepository.valueOf("USER", userId, "DAY", day, "FULL_GENERATION_RESULTS");
        int occupied = counterRepository.valueOf("USER", userId, "DAY", day, "FULL_GENERATION");
        int active = counterRepository.countGenerationReservations(userId, day);
        return new GenerationState(attempts, generationLimit(QuotaType.FULL_GENERATION_ATTEMPTS), results,
                active, occupied, generationLimit(QuotaType.FULL_GENERATION), Math.max(0, occupied-results-active));
    }

    /** Частичная задача расходует одну принятую попытку: UTC сутки + месяц либо только резерв.
     * Несостоявшийся приём откатывается вместе с идемпотентностью; неуспешная задача не восстанавливает попытку.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consumePartialRebuild(Long userId, boolean reserveAllowed) {
        LocalDate day = LocalDate.now(ZoneOffset.UTC);
        LocalDate month = day.withDayOfMonth(1);
        var type = QuotaType.PARTIAL_REBUILD;
        int daily = limitOf(type, false, UsageCounter.PeriodType.DAY);
        int monthly = limitOf(type, false, UsageCounter.PeriodType.MONTH);
        int reserve = limitOf(type, true, UsageCounter.PeriodType.DAY);
        boolean monthBlocked = false;
        if (daily > 0 && monthly > 0 && counterRepository.tryConsumeNative(
                "USER", userId, "DAY", day, type.metric(), 1, daily) == 1) {
            if (counterRepository.tryConsumeNative("USER", userId, "MONTH", month, type.metric(), 1, monthly) == 1) return;
            monthBlocked = true;
            if (counterRepository.tryConsumeNative("USER", userId, "DAY", day, type.metric(), -1, Integer.MAX_VALUE) != 1)
                throw new IllegalStateException("Не удалось отменить суточное списание");
        }
        if (reserveAllowed && reserve > 0 && counterRepository.tryConsumeNative(
                "USER", userId, "DAY", day, type.reserveMetric(), 1, reserve) == 1) return;
        throw new QuotaExceededException(type, (monthBlocked && !reserveAllowed ? month.plusMonths(1) : day.plusDays(1))
                .atStartOfDay().toInstant(ZoneOffset.UTC), reserveAllowed);
    }

    /** Списывает одну операцию личной квоты без резерва. */
    @Transactional(propagation = Propagation.REQUIRED)
    public ConsumeResult consume(Long userId, QuotaType type) {
        consumeInternal(userId, type, false);
        return ConsumeResult.empty();
    }

    /** Списывает операцию с использованием резерва путешественника:
     * сначала основной остаток, затем резерв в даты активной поездки (0.9).
     *
     * @param tripActiveReserve true, если календарь активной поездки покрывает текущие сутки
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public ConsumeResult consumeWithReserve(Long userId, QuotaType type, boolean tripActiveReserve) {
        consumeInternal(userId, type, tripActiveReserve);
        return ConsumeResult.empty();
    }

    /**
     * Чат: одновременно списывает личную и групповую квоту (НФТ-046:
     * «Одновременно списать личное и групповое сообщение»).
     *
     * @param groupTripId id поездки для групповой квоты; null — только личная
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public ConsumeResult consumeChat(Long userId, Long groupTripId, boolean tripActiveReserve) {
        consumeInternal(userId, QuotaType.AI_CHAT, tripActiveReserve);
        if (groupTripId != null) {
            // Общий чат: 50 за сутки на группу (НФТ-046)
            consumeTrip(groupTripId, QuotaType.GROUP_CHAT);
        }
        return ConsumeResult.empty();
    }

    /** Групповая квота чата на поездку. */
    @Transactional(propagation = Propagation.REQUIRED)
    public ConsumeResult consumeTrip(Long tripId, QuotaType type) {
        consume(UsageCounter.Scope.TRIP, tripId, type, false);
        return ConsumeResult.empty();
    }

    /** Поиск мест: 10 за минуту и 100 за сутки (НФТ-046). */
    @Transactional(propagation = Propagation.REQUIRED)
    public ConsumeResult consumeSearch(Long userId) {
        consumeMinute(userId, QuotaType.PLACE_SEARCH);
        consumeInternal(userId, QuotaType.PLACE_SEARCH, false);
        return ConsumeResult.empty();
    }

    // ------------------------------------------------------------------
    // Внутренние операции
    // ------------------------------------------------------------------

    private void consumeInternal(Long userId, QuotaType type, boolean reserveAllowed) {
        if (type==QuotaType.PUBLICATION || type==QuotaType.PUBLICATION_SUBMISSION || type==QuotaType.PUBLICATION_REPORT) {
            LocalDate today=LocalDate.now(ZoneOffset.UTC);
            boolean monthly=type==QuotaType.PUBLICATION;
            LocalDate period=monthly?today.withDayOfMonth(1):today;
            int limit=limitOf(type,false,monthly?UsageCounter.PeriodType.MONTH:UsageCounter.PeriodType.DAY);
            if(limit<1 || limit>10000) throw new ru.shturmanai.exception.ExternalServiceException("Не настроен допустимый лимит публикаций");
            if(counterRepository.tryConsumeNative("USER",userId,monthly?"MONTH":"DAY",period,type.metric(),1,limit)!=1)
                throw new QuotaExceededException(type,(monthly?period.plusMonths(1):period.plusDays(1)).atStartOfDay().toInstant(ZoneOffset.UTC),false);
            return;
        }
        boolean consumed = consume(UsageCounter.Scope.USER, userId, type, false);
        if (consumed) return;

        // Основная квота исчерпана — пробуем резерв путешественника (0.9)
        if (reserveAllowed && type.supportsTravelReserve()) {
            if (consume(UsageCounter.Scope.USER, userId, type, true)) {
                return;
            }
            throw new QuotaExceededException(type, nextDayResetUtc(), true);
        }
        throw new QuotaExceededException(type, nextDayResetUtc(), type.supportsTravelReserve());
    }

    /** Атомарное списание: 1 — резерв создан, 0 — лимит исчерпан. */
    private boolean consume(UsageCounter.Scope scope, Long subjectId, QuotaType type, boolean reserve) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        // Суточный лимит
        int dayLimit = limitOf(type, reserve, UsageCounter.PeriodType.DAY);
        if (dayLimit > 0) {
            String metric = reserve ? type.reserveMetric() : type.metric();
            int updated = counterRepository.tryConsumeNative(
                    scope.name(), subjectId, UsageCounter.PeriodType.DAY.name(), today, metric, 1, dayLimit);
            if (updated == 0) return false;
        }

        // Месячный лимит (только основной; резерв путешественника — суточный)
        if (!reserve && type.hasMonthlyLimit()) {
            int monthLimit = limitOf(type, false, UsageCounter.PeriodType.MONTH);
            LocalDate monthStart = today.withDayOfMonth(1);
            int updated = counterRepository.tryConsumeNative(
                    scope.name(), subjectId, UsageCounter.PeriodType.MONTH.name(), monthStart,
                    type.metric(), 1, monthLimit);
            if (updated == 0) {
                // Откатываем суточное списание: операция не выполнена целиком
                rollbackDay(scope, subjectId, type);
                return false;
            }
        }
        return true;
    }

    /** Минутное окно поиска: 10 за минуту (НФТ-046). */
    private void consumeMinute(Long userId, QuotaType type) {
        int limit = settingsService.getInt("app.quotas." + type.minuteKey(),
                defaultOf(type.minuteKey()));
        if (limit <= 0) return;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDate day = now.toLocalDate();
        String minuteMetric = type.name() + "_MIN#" + MINUTE_FMT.format(now);
        int updated = counterRepository.tryConsumeNative(
                UsageCounter.Scope.USER.name(), userId, UsageCounter.PeriodType.MINUTE.name(),
                day, minuteMetric, 1, limit);
        if (updated == 0) {
            throw new QuotaExceededException(type,
                    now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1).toInstant(ZoneOffset.UTC), false);
        }
    }

    /** Откатывает суточное списание при провале месячного (учёт остаётся консистентным, ГТ-036). */
    private void rollbackDay(UsageCounter.Scope scope, Long subjectId, QuotaType type) {
        try {
            counterRepository.tryConsumeNative(scope.name(), subjectId,
                    UsageCounter.PeriodType.DAY.name(), LocalDate.now(ZoneOffset.UTC),
                    type.metric(), -1, Integer.MAX_VALUE);
        } catch (Exception e) {
            log.error("Не удалось откатить суточное списание {}: {}", type, e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------
    // Лимиты и состояние («Мои лимиты», 0.9)
    // ------------------------------------------------------------------

    public int limitOf(QuotaType type, boolean reserve, UsageCounter.PeriodType period) {
        String key = switch (period) {
            case DAY -> type.dayKey()==null?null:reserve ? reserveDayKey(type) : "app.quotas." + type.dayKey();
            case MONTH -> type.hasMonthlyLimit() ? "app.quotas." + type.monthKey() : null;
            case MINUTE -> type.hasMinuteLimit() ? "app.quotas." + type.minuteKey() : null;
        };
        if (key == null) return 0;
        return settingsService.getInt(key, defaultOf(reserve ? reserveDayKey(type) : periodKey(type, period)));
    }

    private String reserveDayKey(QuotaType type) {
        return switch (type) {
            case AI_CHAT -> "app.quotas.reserve-chat-per-day";
            case PARTIAL_REBUILD -> "app.quotas.reserve-rebuild-per-day";
            default -> "app.quotas." + type.dayKey();
        };
    }

    private String periodKey(QuotaType type, UsageCounter.PeriodType period) {
        return switch (period) {
            case DAY -> "app.quotas." + type.dayKey();
            case MONTH -> type.hasMonthlyLimit() ? "app.quotas." + type.monthKey() : null;
            case MINUTE -> type.hasMinuteLimit() ? "app.quotas." + type.minuteKey() : null;
        };
    }

    private int defaultOf(String key) {
        if (key == null) return 0;
        return defaultValues.getOrDefault(key, 0);
    }

    /** Месячный лимит типа; 0 — месячной квоты нет. */
    public int monthlyLimitOf(QuotaType type) {
        return limitOf(type, false, UsageCounter.PeriodType.MONTH);
    }

    /** Состояние одной квоты для раздела «Мои лимиты». */
    public record QuotaState(
            QuotaType type,
            String label,
            int usedDay,
            int limitDay,
            int remainingDay,
            Integer usedMonth,
            Integer limitMonth,
            Integer remainingMonth,
            int reserveRemaining,
            Instant resetAtUtc,
            List<String> warnings) {
    }

    /** Считает состояние квоты без списания (0.9: раздел «Мои лимиты»). */
    public QuotaState stateOf(Long userId, QuotaType type) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        int limitDay = limitOf(type, false, UsageCounter.PeriodType.DAY);
        int usedDay = counterRepository.valueOf(UsageCounter.Scope.USER.name(), userId,
                UsageCounter.PeriodType.DAY.name(), today, type.metric());
        int reserveUsed = counterRepository.valueOf(UsageCounter.Scope.USER.name(), userId,
                UsageCounter.PeriodType.DAY.name(), today, type.reserveMetric());
        int reserveLimit = type.supportsTravelReserve()
                ? limitOf(type, true, UsageCounter.PeriodType.DAY) : 0;

        Integer usedMonth = null;
        Integer limitMonth = null;
        Integer remainingMonth = null;
        if (type.hasMonthlyLimit()) {
            limitMonth = limitOf(type, false, UsageCounter.PeriodType.MONTH);
            usedMonth = counterRepository.valueOf(UsageCounter.Scope.USER.name(), userId,
                    UsageCounter.PeriodType.MONTH.name(), today.withDayOfMonth(1), type.metric());
            remainingMonth = Math.max(0, limitMonth - usedMonth);
        }

        int remainingDay = Math.max(0, limitDay - usedDay);
        List<String> warnings = new ArrayList<>();
        if (limitDay > 0) {
            int percent = usedDay * 100 / limitDay;
            // 0.9: уведомить при достижении 80%, 100% и восстановлении
            if (remainingDay == 0) {
                warnings.add("Дневной лимит «" + type.label() + "» исчерпан"
                        + (reserveLimit > 0 ? ", доступен резерв путешественника" : ""));
            }
            if (percent >= WARNING_THRESHOLD_PERCENT) {
                warnings.add("Использовано " + percent + "% дневного лимита «" + type.label() + "»");
            }
        }
        if(type==QuotaType.PUBLICATION && remainingMonth!=null && limitMonth>0
                && 100L*usedMonth>=80L*limitMonth) {
            warnings.add("Месячный лимит публикаций: использовано "+usedMonth+" из "+limitMonth);
        }
        return new QuotaState(type, type.label(), usedDay, limitDay, remainingDay,
                usedMonth, limitMonth, remainingMonth,
                Math.max(0, reserveLimit - reserveUsed),
                type==QuotaType.PUBLICATION?today.withDayOfMonth(1).plusMonths(1).atStartOfDay().toInstant(ZoneOffset.UTC):nextDayResetUtc(), List.copyOf(warnings));
    }

    /** Момент сброса суточных квот: 00:00 UTC следующих суток (НФТ-046). */
    public Instant nextDayResetUtc() {
        return LocalDate.now(ZoneOffset.UTC).plusDays(1)
                .atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    /** Локальное время сброса для показа пользователю (0.9, НФТ-046). */
    public String resetLocal(String timezone) {
        java.time.ZoneId zone;
        try {
            zone = java.time.ZoneId.of(timezone == null || timezone.isBlank()
                    ? "Europe/Moscow" : timezone);
        } catch (Exception e) {
            zone = java.time.ZoneId.of("Europe/Moscow");
        }
        LocalDateTime reset = LocalDateTime.ofInstant(nextDayResetUtc(), zone);
        return HH_MM.format(reset) + " " + zone.getId();
    }

    // Значения по умолчанию из ТЗ 5.0, НФТ-046 (когда нет ни БД, ни конфигурации)
    private static final java.util.Map<String, Integer> defaultValues = java.util.Map.ofEntries(
            java.util.Map.entry("app.quotas.full-generation-per-day", 2),
            java.util.Map.entry("app.quotas.full-generation-attempts-per-day", 5),
            java.util.Map.entry("app.quotas.partial-rebuild-per-day", 5),
            java.util.Map.entry("app.quotas.partial-rebuild-per-month", 20),
            java.util.Map.entry("app.quotas.ai-chat-per-day", 20),
            java.util.Map.entry("app.quotas.ai-chat-per-month", 150),
            java.util.Map.entry("app.quotas.group-chat-per-day", 50),
            java.util.Map.entry("app.quotas.place-search-per-minute", 10),
            java.util.Map.entry("app.quotas.place-search-per-day", 100),
            java.util.Map.entry("app.quotas.packing-per-day", 3),
            java.util.Map.entry("app.quotas.weather-advice-per-day", 3),
            java.util.Map.entry("app.quotas.pdf-export-per-day", 10),
            java.util.Map.entry("app.quotas.publication-per-month", 5),
            java.util.Map.entry("app.quotas.publication-submissions-per-day", 5),
            java.util.Map.entry("app.quotas.publication-reports-per-day", 5),
            java.util.Map.entry("app.quotas.reserve-chat-per-day", 10),
            java.util.Map.entry("app.quotas.reserve-rebuild-per-day", 2)
    );
}
