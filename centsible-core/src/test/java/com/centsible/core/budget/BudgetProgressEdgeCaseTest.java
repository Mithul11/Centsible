package com.centsible.core.budget;

import com.centsible.core.budget.BudgetProgress.Alert;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 80% / 100% boundaries against the 2-decimal display rounding. */
class BudgetProgressEdgeCaseTest {

    /**
     * 7,999.50 of 10,000: exact percent = 799,950 / 10,000 = 79.995. Displayed HALF_EVEN at 2 decimals: the kept 9
     * is odd, so the tie rounds up to 80.00. The alert uses the exact ratio, 79.995 < 80: no alert.
     */
    @Test
    void displays_80_00_without_an_alert_when_the_exact_ratio_is_below_80() {
        BudgetProgress progress = BudgetProgress.of(Money.inr("10000"), Money.inr("7999.50"));
        assertThat(progress.percentUsed()).isEqualByComparingTo("80.00");
        assertThat(progress.alert()).isEqualTo(Alert.NONE);
        assertThat(progress.remaining()).isEqualTo(Money.inr("2000.50"));
    }

    @Test
    void half_even_display_tie_rounds_down_to_an_even_digit() {
        // 7,998.50 / 10,000 = 79.985 -> 79.98 (the kept 8 is even)
        assertThat(BudgetProgress.of(Money.inr("10000"), Money.inr("7998.50")).percentUsed())
                .isEqualByComparingTo("79.98");
    }

    @Test
    void displays_100_00_but_is_not_over_budget_just_below_the_limit() {
        // 9,999.50 / 10,000 = 99.995 -> 100.00 displayed; exact ratio below 100: NEAR_LIMIT, 0.50 left
        BudgetProgress progress = BudgetProgress.of(Money.inr("10000"), Money.inr("9999.50"));
        assertThat(progress.percentUsed()).isEqualByComparingTo("100.00");
        assertThat(progress.alert()).isEqualTo(Alert.NEAR_LIMIT);
        assertThat(progress.overBudget()).isFalse();
        assertThat(progress.remaining()).isEqualTo(Money.inr("0.50"));
    }

    @Test
    void exactly_80_percent_with_different_scales() {
        BudgetProgress progress = BudgetProgress.of(Money.inr("10000.0000"), Money.inr("8000.0"));
        assertThat(progress.percentUsed()).isEqualByComparingTo("80.00");
        assertThat(progress.alert()).isEqualTo(Alert.NEAR_LIMIT);
    }

    /**
     * Budget 333.33: 80% of it is 266.664 exactly. 266.664 * 100 / 333.33 = 80 -> NEAR_LIMIT.
     * 266.6639 is 0.0001 short: 26,666.39 / 333.33 = 79.99997 -> displayed 80.00, but no alert.
     */
    @Test
    void exactly_80_percent_of_an_awkward_budget() {
        BudgetProgress at = BudgetProgress.of(Money.inr("333.33"), Money.inr("266.664"));
        assertThat(at.percentUsed()).isEqualByComparingTo("80.00");
        assertThat(at.alert()).isEqualTo(Alert.NEAR_LIMIT);

        BudgetProgress below = BudgetProgress.of(Money.inr("333.33"), Money.inr("266.6639"));
        assertThat(below.percentUsed()).isEqualByComparingTo("80.00");
        assertThat(below.alert()).isEqualTo(Alert.NONE);
    }

    @Test
    void smallest_and_largest_budgets() {
        BudgetProgress tiny = BudgetProgress.of(Money.inr("0.0001"), Money.inr("0.0001"));
        assertThat(tiny.percentUsed()).isEqualByComparingTo("100.00");
        assertThat(tiny.alert()).isEqualTo(Alert.LIMIT_REACHED);

        BudgetProgress huge = BudgetProgress.of(Money.inr("999999999999.99"), Money.inr("799999999999.992"));
        // 799,999,999,999.992 * 100 / 999,999,999,999.99 = 80 exactly
        assertThat(huge.percentUsed()).isEqualByComparingTo("80.00");
        assertThat(huge.alert()).isEqualTo(Alert.NEAR_LIMIT);
    }

    @Test
    void far_over_a_tiny_budget() {
        // 50 / 0.01 * 100 = 500,000.00 %
        BudgetProgress progress = BudgetProgress.of(Money.inr("0.01"), Money.inr("50"));
        assertThat(progress.percentUsed()).isEqualByComparingTo("500000.00");
        assertThat(progress.remaining()).isEqualTo(Money.inr("-49.99"));
        assertThat(progress.overBudget()).isTrue();
    }
}
