package ru.shturmanai.service.quota;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.shturmanai.entity.UsageCounter;
import ru.shturmanai.exception.QuotaExceededException;
import ru.shturmanai.repository.UsageCounterRepository;
import ru.shturmanai.service.SettingsService;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/** Раздельные квоты и резерв путешественника (ТЗ 5.0, 0.9, НФТ-046, V5-09). */
@ExtendWith(MockitoExtension.class)
class QuotaServiceTest {

    @Mock private UsageCounterRepository counters;
    @Mock private SettingsService settings;

    private QuotaService quotaService;

    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        quotaService = new QuotaService(counters, settings);
        // Лимиты по умолчанию из ТЗ 0.9
        lenient().when(settings.getInt(anyString(), anyInt())).thenAnswer(inv -> inv.getArgument(1));
    }

    @Test
    @DisplayName("третья полная генерация за сутки отклоняется (2 за сутки, V5-09)")
    void thirdFullGenerationRejected() {
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("FULL_GENERATION"),
                eq(1), anyInt())).thenReturn(0);
        assertThatThrownBy(() -> quotaService.consume(7L, QuotaType.FULL_GENERATION))
                .isInstanceOf(QuotaExceededException.class)
                .hasMessageContaining("полных генераций");
    }

    @Test
    @DisplayName("резерв не действует на полные генерации (0.9)")
    void reserveNotAppliedToFullGeneration() {
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("FULL_GENERATION"),
                eq(1), anyInt())).thenReturn(0);
        assertThatThrownBy(() -> quotaService.consumeWithReserve(7L, QuotaType.FULL_GENERATION, true))
                .isInstanceOf(QuotaExceededException.class)
                .hasMessageContaining("полных генераций");
    }

    @Test
    @DisplayName("частичное перестроение: основной лимит исчерпан — доступен резерв в даты поездки")
    void rebuildFallsBackToReserve() {
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("PARTIAL_REBUILD"),
                eq(1), anyInt())).thenReturn(0);
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("PARTIAL_REBUILD_RESERVE"),
                eq(1), anyInt())).thenReturn(1);
        assertThat(quotaService.consumeWithReserve(7L, QuotaType.PARTIAL_REBUILD, true)).isNotNull();
    }

    @Test
    @DisplayName("вне дат активной поездки резерв недоступен (V5-09: смена дат резерв не возвращает)")
    void reserveRequiresActiveTripDates() {
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("AI_CHAT"),
                eq(1), anyInt())).thenReturn(0);
        assertThatThrownBy(() -> quotaService.consumeWithReserve(7L, QuotaType.AI_CHAT, false))
                .isInstanceOf(QuotaExceededException.class)
                .hasMessageContaining("резерв");
    }

    @Test
    @DisplayName("резерв исчерпан — исключение с пометкой reserveAllowed")
    void reserveExhausted() {
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("AI_CHAT"),
                eq(1), anyInt())).thenReturn(0);
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("AI_CHAT_RESERVE"),
                eq(1), anyInt())).thenReturn(0);
        assertThatThrownBy(() -> quotaService.consumeWithReserve(7L, QuotaType.AI_CHAT, true))
                .isInstanceOf(QuotaExceededException.class)
                .extracting(e -> ((QuotaExceededException) e).isReserveAllowed())
                .isEqualTo(true);
    }

    @Test
    @DisplayName("месячный лимит чата учитывается отдельно, суточное списание откатывается")
    void monthlyLimitConsumed() {
        LocalDate monthStart = TODAY.withDayOfMonth(1);
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("AI_CHAT"),
                eq(1), anyInt())).thenReturn(1);
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("MONTH"), eq(monthStart), eq("AI_CHAT"),
                eq(1), anyInt())).thenReturn(0);
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("AI_CHAT"),
                eq(-1), eq(Integer.MAX_VALUE))).thenReturn(1);
        assertThatThrownBy(() -> quotaService.consume(7L, QuotaType.AI_CHAT))
                .isInstanceOf(QuotaExceededException.class);
    }

    @Test
    @DisplayName("групповой чат списывает квоту группы (50 за сутки на группу)")
    void groupChatConsumesTripScope() {
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("AI_CHAT"),
                eq(1), anyInt())).thenReturn(1);
        when(counters.tryConsumeNative(eq("USER"), eq(7L), eq("MONTH"), eq(TODAY.withDayOfMonth(1)),
                eq("AI_CHAT"), eq(1), anyInt())).thenReturn(1);
        when(counters.tryConsumeNative(eq("TRIP"), eq(42L), eq("DAY"), eq(TODAY), eq("GROUP_CHAT"),
                eq(1), anyInt())).thenReturn(1);
        assertThat(quotaService.consumeChat(7L, 42L, false)).isNotNull();
    }

    @Test
    @DisplayName("сброс суточных квот — 00:00 UTC следующих суток (НФТ-046)")
    void resetAtMidnightUtc() {
        Instant reset = quotaService.nextDayResetUtc();
        assertThat(reset.atZone(ZoneOffset.UTC).toLocalDate()).isEqualTo(TODAY.plusDays(1));
        assertThat(reset.atZone(ZoneOffset.UTC).toLocalTime().toString()).isEqualTo("00:00");
    }

    @Test
    @DisplayName("состояние квоты: предупреждения при 100% и 80%")
    void stateWarnings() {
        when(counters.valueOf(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("FULL_GENERATION"))).thenReturn(2);
        when(counters.valueOf(eq("USER"), eq(7L), eq("DAY"), eq(TODAY), eq("FULL_GENERATION_RESERVE"))).thenReturn(0);
        QuotaService.QuotaState state = quotaService.stateOf(7L, QuotaType.FULL_GENERATION);
        assertThat(state.remainingDay()).isZero();
        assertThat(state.warnings()).anyMatch(w -> w.contains("исчерпан"));
        assertThat(state.warnings()).anyMatch(w -> w.contains("100%"));
    }

    @Test
    @DisplayName("лимиты читаются из настроек и могут переопределяться без сборки (НФТ-046)")
    void limitsFromSettings() {
        when(settings.getInt(eq("app.quotas.full-generation-per-day"), anyInt())).thenReturn(5);
        assertThat(quotaService.limitOf(QuotaType.FULL_GENERATION, false, UsageCounter.PeriodType.DAY)).isEqualTo(5);
        assertThat(quotaService.limitOf(QuotaType.AI_CHAT, false, UsageCounter.PeriodType.MONTH)).isEqualTo(150);
    }
}
