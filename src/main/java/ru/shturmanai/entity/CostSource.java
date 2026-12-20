package ru.shturmanai.entity;

/**
 * Источник стоимости (ТЗ 5.0, раздел 8.2, ФТ-048, ГТ-054).
 * TARIFF из ФТ-048 соответствует подтверждённому PROVIDER или утверждённому REFERENCE.
 */
public enum CostSource {
    /** Стоимость прямо предоставлена поставщиком. */
    PROVIDER,
    /** Значение взято из утверждённого справочника. */
    REFERENCE,
    /** Вычисленная системой оценка. */
    ESTIMATE,
    /** Значение введено пользователем. */
    MANUAL;

    public String label() {
        return switch (this) {
            case PROVIDER -> "Тариф поставщика";
            case REFERENCE -> "Справочник";
            case ESTIMATE -> "Оценка системы";
            case MANUAL -> "Значение пользователя";
        };
    }
}
