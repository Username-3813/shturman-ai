package ru.shturmanai.ai;

import tools.jackson.databind.json.JsonMapper;

import java.util.Locale;

/**
 * Параметры темпа (ТЗ 5.0, ГТ-050): предел основных мест в день,
 * буфер между точками и предел одного автоматического переезда.
 * Спокойный 5/20/30, умеренный 7/10/45, насыщенный 10/5/60,
 * индивидуальный — задаёт пользователь в пределах доступного профиля.
 */
public record PacePolicy(int maxPointsPerDay, int bufferMinutes, int maxTransferMinutes) {

    public static final PacePolicy SLOW = new PacePolicy(5, 20, 30);
    public static final PacePolicy MODERATE = new PacePolicy(7, 10, 45);
    public static final PacePolicy INTENSE = new PacePolicy(10, 5, 60);

    public PacePolicy {
        if (maxPointsPerDay < 1) maxPointsPerDay = 1;
        if (bufferMinutes < 0) bufferMinutes = 0;
        if (maxTransferMinutes < 5) maxTransferMinutes = 5;
    }

    /**
     * Политика для режима поездки. Для INDIVIDUAL значения читаются из
     * pace_settings (JSON поездки); неизвестные/недопустимые поля заменяются
     * умеренными значениями. Явное ограничение пользователя применяется
     * только если оно строже базового профиля не делает день нереализуемым.
     */
    public static PacePolicy of(Pace pace, String paceSettingsJson, JsonMapper jsonMapper) {
        Pace p = pace == null ? Pace.MODERATE : pace.normalized();
        if (p != Pace.INDIVIDUAL) {
            return switch (p) {
                case SLOW -> SLOW;
                case INTENSE -> INTENSE;
                default -> MODERATE;
            };
        }
        int points = MODERATE.maxPointsPerDay;
        int buffer = MODERATE.bufferMinutes;
        int transfer = MODERATE.maxTransferMinutes;
        if (paceSettingsJson != null && !paceSettingsJson.isBlank()) {
            try {
                IndividualSettings settings = jsonMapper.readValue(paceSettingsJson, IndividualSettings.class);
                if (settings != null) {
                    if (settings.maxPointsPerDay() != null) points = settings.maxPointsPerDay();
                    if (settings.bufferMinutes() != null) buffer = settings.bufferMinutes();
                    if (settings.maxTransferMinutes() != null) transfer = settings.maxTransferMinutes();
                }
            } catch (Exception ignored) {
                // некорректные настройки индивидуального темпа заменяются умеренными
            }
        }
        // Доступный профиль: от спокойного до насыщенного
        points = Math.max(1, Math.min(14, points));
        buffer = Math.max(0, Math.min(60, buffer));
        transfer = Math.max(5, Math.min(120, transfer));
        return new PacePolicy(points, buffer, transfer);
    }

    /** Настройки индивидуального темпа (0.4: «Задаёт пользователь»). */
    public record IndividualSettings(Integer maxPointsPerDay, Integer bufferMinutes, Integer maxTransferMinutes) {

        public String toJson(JsonMapper jsonMapper) {
            return jsonMapper.writeValueAsString(this);
        }

        public static IndividualSettings parse(String json, JsonMapper jsonMapper) {
            if (json == null || json.isBlank()) return null;
            try {
                return jsonMapper.readValue(json, IndividualSettings.class);
            } catch (Exception e) {
                return null;
            }
        }

        public IndividualSettings clamped() {
            Integer p = maxPointsPerDay == null ? null : Math.max(1, Math.min(14, maxPointsPerDay));
            Integer b = bufferMinutes == null ? null : Math.max(0, Math.min(60, bufferMinutes));
            Integer t = maxTransferMinutes == null ? null : Math.max(5, Math.min(120, maxTransferMinutes));
            return new IndividualSettings(p, b, t);
        }

        public boolean isEmpty() {
            return maxPointsPerDay == null && bufferMinutes == null && maxTransferMinutes == null;
        }

        public String humanLabel() {
            StringBuilder sb = new StringBuilder("индивидуальный");
            if (maxPointsPerDay != null) {
                sb.append(" (до ").append(maxPointsPerDay).append(" основных мест в день");
                if (bufferMinutes != null) sb.append(", пауза ").append(bufferMinutes).append(" мин");
                sb.append(")");
            }
            return sb.toString().toLowerCase(Locale.ROOT);
        }
    }
}
