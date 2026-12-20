package ru.shturmanai.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** Пороги бюджета ТЗ 5.0 (0.5, V5-05): границы на копейку, без округления процентов. */
class BudgetStateTest {

    private static final BigDecimal B = new BigDecimal("50000");

    @Test
    @DisplayName("45 000 → GREEN, 50 000 → YELLOW, 55 000 → ORANGE, 55 000,01 → RED")
    void v5_05Boundaries() {
        assertThat(BudgetState.of(new BigDecimal("45000"), B)).isEqualTo(BudgetState.GREEN);
        assertThat(BudgetState.of(new BigDecimal("50000"), B)).isEqualTo(BudgetState.YELLOW);
        assertThat(BudgetState.of(new BigDecimal("55000"), B)).isEqualTo(BudgetState.ORANGE);
        assertThat(BudgetState.of(new BigDecimal("55000.01"), B)).isEqualTo(BudgetState.RED);
    }

    @Test
    @DisplayName("граница 90% включительно и плюс копейка")
    void greenBoundary() {
        assertThat(BudgetState.of(new BigDecimal("45000.00"), B)).isEqualTo(BudgetState.GREEN);
        assertThat(BudgetState.of(new BigDecimal("45000.01"), B)).isEqualTo(BudgetState.YELLOW);
    }

    @Test
    @DisplayName("при бюджете 0 положительная сумма превышает предел без деления (ТЗ 0.5)")
    void zeroBudget() {
        assertThat(BudgetState.of(new BigDecimal("0.01"), BigDecimal.ZERO)).isEqualTo(BudgetState.RED);
        assertThat(BudgetState.of(BigDecimal.ZERO, BigDecimal.ZERO)).isEqualTo(BudgetState.GREEN);
    }

    @Test
    @DisplayName("нулевая сумма при бюджете — GREEN")
    void zeroTotal() {
        assertThat(BudgetState.of(null, B)).isEqualTo(BudgetState.GREEN);
    }
}
