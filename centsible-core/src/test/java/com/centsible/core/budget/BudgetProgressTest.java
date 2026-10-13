package com.centsible.core.budget;

import com.centsible.core.budget.BudgetProgress.Alert;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BudgetProgressTest {

    /**
     * Budget 12,000, spent 4,000.50.
     * remaining = 12,000 - 4,000.50 = 7,999.50
     * percent   = 4,000.50 * 100 / 12,000 = 400,050 / 12,000 = 33.3375 -> 33.34 (the dropped 75 is above half)
     */
    @Test
    void progress_with_rounded_percent() {
        BudgetProgress progress = BudgetProgress.of(Money.inr("12000"), Money.inr("4000.50"));
        assertThat(progress.remaining()).isEqualTo(Money.inr("7999.50"));
        assertThat(progress.percentUsed()).isEqualByComparingTo("33.34");
        assertThat(progress.percentUsed().scale()).isEqualTo(2);
        assertThat(progress.alert()).isEqualTo(Alert.NONE);
        assertThat(progress.overBudget()).isFalse();
    }

    @Test
    void half_even_percent_rounding() {
        // 1.25 * 100 / 1000 = 0.125 -> 0.12 (tie, 2 is even); 1.35 * 100 / 1000 = 0.135 -> 0.14 (tie, 4 is even)
        assertThat(BudgetProgress.of(Money.inr("1000"), Money.inr("1.25")).percentUsed()).isEqualByComparingTo("0.12");
        assertThat(BudgetProgress.of(Money.inr("1000"), Money.inr("1.35")).percentUsed()).isEqualByComparingTo("0.14");
    }

    @Test
    void eighty_percent_alert_uses_the_exact_ratio_not_the_rounded_percent() {
        BudgetProgress below = BudgetProgress.of(Money.inr("10000"), Money.inr("7999.9999"));
        assertThat(below.percentUsed()).isEqualByComparingTo("80.00");
        assertThat(below.alert()).isEqualTo(Alert.NONE);

        BudgetProgress at = BudgetProgress.of(Money.inr("10000"), Money.inr("8000"));
        assertThat(at.alert()).isEqualTo(Alert.NEAR_LIMIT);
    }

    @Test
    void hundred_percent_alert_and_over_budget() {
        BudgetProgress justUnder = BudgetProgress.of(Money.inr("5000"), Money.inr("4999.9999"));
        assertThat(justUnder.percentUsed()).isEqualByComparingTo("100.00");
        assertThat(justUnder.alert()).isEqualTo(Alert.NEAR_LIMIT);

        BudgetProgress exactly = BudgetProgress.of(Money.inr("5000.0"), Money.inr("5000.00"));
        assertThat(exactly.alert()).isEqualTo(Alert.LIMIT_REACHED);
        assertThat(exactly.remaining().isZero()).isTrue();
        assertThat(exactly.overBudget()).isFalse();

        BudgetProgress over = BudgetProgress.of(Money.inr("5000"), Money.inr("6250"));
        // 6250 * 100 / 5000 = 125.00; remaining = -1250 (not clamped)
        assertThat(over.percentUsed()).isEqualByComparingTo("125.00");
        assertThat(over.remaining()).isEqualTo(Money.inr("-1250"));
        assertThat(over.overBudget()).isTrue();
        assertThat(over.alert()).isEqualTo(Alert.LIMIT_REACHED);
    }

    @Test
    void nothing_spent() {
        BudgetProgress progress = BudgetProgress.of(Money.inr("3000"), Money.zeroInr());
        assertThat(progress.percentUsed()).isEqualByComparingTo("0");
        assertThat(progress.remaining()).isEqualTo(Money.inr("3000"));
    }

    @Test
    void budget_must_be_positive() {
        assertThatThrownBy(() -> BudgetProgress.of(Money.zeroInr(), Money.zeroInr()))
                .isInstanceOf(DomainValidationException.class);
    }
}
