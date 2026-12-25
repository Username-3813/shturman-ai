package ru.shturmanai.service.quota;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.shturmanai.dto.response.MyLimitsResponse;
import ru.shturmanai.entity.Trip;
import ru.shturmanai.entity.TripStatus;
import ru.shturmanai.repository.TripRepository;
import ru.shturmanai.repository.TripMemberRepository;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Раздел «Мои лимиты» (ТЗ 5.0, 0.9): остатки дня, месяца, резерва и время
 * восстановления. Резерв путешественника активен, когда даты одной активной
 * поездки аккаунта покрывают текущие сутки; календарь поездки определяет
 * право на резерв. Смена дат или переключение поездки резерв не восстанавливает.
 */
@Service
public class MyLimitsService {

    private static final List<QuotaType> SHOWN = List.of(
            QuotaType.FULL_GENERATION,
            QuotaType.PARTIAL_REBUILD,
            QuotaType.AI_CHAT,
            QuotaType.GROUP_CHAT,
            QuotaType.PLACE_SEARCH,
            QuotaType.PACKING,
            QuotaType.WEATHER_ADVICE,
            QuotaType.PDF_EXPORT,
            QuotaType.PUBLICATION,QuotaType.PUBLICATION_SUBMISSION,QuotaType.PUBLICATION_REPORT);

    private final QuotaService quotaService;
    private final TripRepository tripRepository;
    private final TripMemberRepository memberRepository;
    private final String displayTimezone;

    public MyLimitsService(QuotaService quotaService,
                           TripRepository tripRepository,
                           TripMemberRepository memberRepository,
                           @Value("${app.default-timezone:Europe/Moscow}") String displayTimezone) {
        this.quotaService = quotaService;
        this.tripRepository = tripRepository;
        this.memberRepository = memberRepository;
        this.displayTimezone = displayTimezone;
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public MyLimitsResponse limits(Long userId) {
        boolean reserveActive = reserveActive(userId);
        List<MyLimitsResponse.QuotaStateResponse> quotas = new ArrayList<>();
        for (QuotaType type : SHOWN) {
            QuotaService.QuotaState state = quotaService.stateOf(userId, type);
            quotas.add(new MyLimitsResponse.QuotaStateResponse(
                    type.name(),
                    state.label(),
                    state.usedDay(),
                    state.limitDay(),
                    state.remainingDay(),
                    state.usedMonth(),
                    state.limitMonth(),
                    state.remainingMonth(),
                    state.reserveRemaining(),
                    state.resetAtUtc().toString(),
                    summary(type, state),
                    state.warnings()));
        }
        return new MyLimitsResponse(
                quotaService.resetLocal(displayTimezone),
                quotaService.nextDayResetUtc().toString(),
                reserveActive,
                List.copyOf(quotas), quotaService.generationState(userId));
    }

    /** Резерв активен: поездка покрывает сегодня и не завершена (0.9). */
    private boolean reserveActive(Long userId) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        List<TripStatus> statuses = List.of(TripStatus.DRAFT, TripStatus.PLANNING,
                TripStatus.READY, TripStatus.ACTIVE);
        List<Trip> owned = tripRepository.findByOwnerId(userId);
        if (owned.stream().anyMatch(t -> statuses.contains(t.getStatus())
                && !today.isBefore(t.getStartDate()) && !today.isAfter(t.getEndDate()))) {
            return true;
        }
        // Участник: резерв действует и в совместной активной поездке (0.7)
        List<Trip> memberTrips = memberRepository.findByUserId(userId).stream()
                .map(m -> tripRepository.findById(m.getTripId()).orElse(null))
                .filter(t -> t != null && statuses.contains(t.getStatus()))
                .toList();
        return memberTrips.stream().anyMatch(t ->
                !today.isBefore(t.getStartDate()) && !today.isAfter(t.getEndDate()));
    }

    /** Подпись по примеру ТЗ 0.9: «Осталась 1 из 2 за сутки». */
    private String summary(QuotaType type, QuotaService.QuotaState state) {
        if(type==QuotaType.PUBLICATION) return "Осталось "+state.remainingMonth()+" из "+state.limitMonth()+" за месяц";
        if (state.limitDay() <= 0) return "Без суточного лимита";
        int remaining = state.remainingDay();
        if (remaining == 0 && state.reserveRemaining() > 0) {
            return "Суточный лимит исчерпан, доступен резерв: " + state.reserveRemaining();
        }
        String word;
        if (remaining == 1) word = "Осталась 1";
        else if (remaining % 10 == 1 && remaining % 100 != 11) word = "Осталось " + remaining;
        else if (remaining % 10 >= 2 && remaining % 10 <= 4
                && (remaining % 100 < 10 || remaining % 100 >= 20)) word = "Осталось " + remaining;
        else word = "Осталось " + remaining;
        return word + " из " + state.limitDay() + " за сутки";
    }
}
