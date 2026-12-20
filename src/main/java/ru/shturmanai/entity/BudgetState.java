package ru.shturmanai.entity;

import java.math.BigDecimal;

/**
 * Состояние бюджета по порогам ТЗ 5.0, раздел 0.5. Сравнение без округления процентов:
 * GREEN до 90% включительно, YELLOW до 100%, ORANGE до 110% (нужно подтверждение владельца),
 * RED свыше 110% или при нулевом бюджете с положительной суммой.
 */
public enum BudgetState {
    GREEN,
    YELLOW,
    ORANGE,
    RED;

    /** Подпись для интерфейса. */
    public String label() {
        return switch (this) {
            case GREEN -> "В пределах бюджета";
            case YELLOW -> "Бюджет близок к лимиту";
            case ORANGE -> "Превышение до 10%: нужно подтверждение";
            case RED -> "Превышение более 10%";
        };
    }

    /**
     * Вычисляет состояние по известной сумме и лимиту (ГТ-056, V5-05).
     * Сравнения выполняются умножением на 100, без деления и округления процентов.
     */
    public static BudgetState of(BigDecimal knownTotal, BigDecimal budget) {
        BigDecimal total = knownTotal == null ? BigDecimal.ZERO : knownTotal;
        if (budget.signum() == 0) {
            // ТЗ 0.5: при B = 0 положительная сумма превышает предел, деление не выполнять
            return total.signum() > 0 ? RED : GREEN;
        }
        // Сравнение без округления процентов: total/100 ≤ budget×90/100 ⇔ total×100 ≤ budget×90
        BigDecimal total100 = total.multiply(BigDecimal.valueOf(100));
        if (total100.compareTo(budget.multiply(BigDecimal.valueOf(90))) <= 0) return GREEN;
        if (total100.compareTo(budget.multiply(BigDecimal.valueOf(100))) <= 0) return YELLOW;
        if (total100.compareTo(budget.multiply(BigDecimal.valueOf(110))) <= 0) return ORANGE;
        return RED;
    }
}
