package ru.shturmanai.ai;

/**
 * Темп поездки (ТЗ 5.0, раздел 0.4, ФТ-010, ГТ-050, V5-04).
 * Четыре режима: спокойный, умеренный, насыщенный и индивидуальный.
 * NORMAL и FAST — устаревшие значения прежних редакций ТЗ; при чтении
 * старых задач они отображаются на новые (нормализация в normalized()).
 */
public enum Pace {
    SLOW,
    MODERATE,
    INTENSE,
    INDIVIDUAL,
    /** Устаревшее значение (ТЗ 4.x): трактуется как MODERATE. */
    NORMAL,
    /** Устаревшее значение (ТЗ 4.x): трактуется как INTENSE. */
    FAST;

    /** Нормализует устаревшие значения к четырём актуальным режимам. */
    public Pace normalized() {
        return switch (this) {
            case NORMAL -> MODERATE;
            case FAST -> INTENSE;
            default -> this;
        };
    }

    /** Название режима для интерфейса. */
    public String label() {
        Pace p = normalized();
        return switch (p) {
            case SLOW -> "Спокойный";
            case MODERATE -> "Умеренный";
            case INTENSE -> "Насыщенный";
            case INDIVIDUAL -> "Индивидуальный";
            default -> p.name();
        };
    }
}
