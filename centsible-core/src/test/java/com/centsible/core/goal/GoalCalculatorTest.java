package com.centsible.core.goal;

import com.centsible.core.goal.GoalCalculator.GoalProgress;
import com.centsible.core.goal.GoalCalculator.Status;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class GoalCalculatorTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    /**
     * Target 1,20,000 by 31 Mar 2027; today 13 Oct 2026. Saved before October 30,000; 5,000 contributed in October.
     * monthsRemaining = Oct, Nov, Dec, Jan, Feb, Mar = 6
     * requiredMonthly = (120,000 - 30,000) / 6 = 15,000
     * stillToSaveThisMonth = 15,000 - 5,000 = 10,000
     * saved = 35,000; remaining = 85,000; percent = 35,000 * 100 / 120,000 = 29.1666... -> 29.17
     */
    @Test
    void required_monthly_amount_over_remaining_months() {
        GoalProgress progress = GoalCalculator.compute(inr("120000"), LocalDate.of(2027, 3, 31), inr("30000"),
                inr("5000"), LocalDate.of(2026, 10, 13));
        assertThat(progress.monthsRemaining()).isEqualTo(6);
        assertThat(progress.requiredMonthly()).isEqualTo(inr("15000"));
        assertThat(progress.stillToSaveThisMonth()).isEqualTo(inr("10000"));
        assertThat(progress.saved()).isEqualTo(inr("35000"));
        assertThat(progress.remaining()).isEqualTo(inr("85000"));
        assertThat(progress.percentSaved()).isEqualByComparingTo("29.17");
        assertThat(progress.status()).isEqualTo(Status.IN_PROGRESS);
    }

    @Test
    void month_counting_at_boundaries() {
        // last day of a month and a target on the first of the next: both months count
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2026, 10, 31), LocalDate.of(2026, 11, 1))).isEqualTo(2);
        // first day of the target month
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 1))).isEqualTo(1);
        // same month, target at the end
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28))).isEqualTo(1);
        // leap day
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2028, 2, 29), LocalDate.of(2028, 2, 29))).isEqualTo(1);
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2028, 1, 31), LocalDate.of(2028, 2, 29))).isEqualTo(2);
        // year boundary
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1))).isEqualTo(2);
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2026, 1, 15), LocalDate.of(2027, 1, 14))).isEqualTo(13);
        // past
        assertThat(GoalCalculator.monthsRemaining(LocalDate.of(2026, 10, 13), LocalDate.of(2026, 10, 12))).isZero();
    }

    @Test
    void non_terminating_division_rounds_half_even_to_four_places() {
        // 1,00,000 / 3 = 33,333.3333...
        GoalProgress progress = GoalCalculator.compute(inr("100000"), LocalDate.of(2026, 12, 15), inr("0"), inr("0"),
                LocalDate.of(2026, 10, 1));
        assertThat(progress.monthsRemaining()).isEqualTo(3);
        assertThat(progress.requiredMonthly()).isEqualTo(inr("33333.3333"));
    }

    @Test
    void contributing_more_than_required_this_month_leaves_nothing_still_to_save() {
        GoalProgress progress = GoalCalculator.compute(inr("60000"), LocalDate.of(2027, 3, 31), inr("0"), inr("20000"),
                LocalDate.of(2026, 10, 13));
        // 60,000 / 6 = 10,000 required; 20,000 contributed -> 0 still to save (never negative)
        assertThat(progress.requiredMonthly()).isEqualTo(inr("10000"));
        assertThat(progress.stillToSaveThisMonth().isZero()).isTrue();
    }

    @Test
    void achieved_goal_needs_nothing() {
        GoalProgress progress = GoalCalculator.compute(inr("50000.0"), LocalDate.of(2027, 1, 1), inr("45000"),
                inr("5000.00"), LocalDate.of(2026, 10, 13));
        assertThat(progress.status()).isEqualTo(Status.ACHIEVED);
        assertThat(progress.requiredMonthly().isZero()).isTrue();
        assertThat(progress.remaining().isZero()).isTrue();
        assertThat(progress.percentSaved()).isEqualByComparingTo("100");
    }

    @Test
    void overdue_goal_needs_the_whole_outstanding_amount_now() {
        GoalProgress progress = GoalCalculator.compute(inr("50000"), LocalDate.of(2026, 9, 30), inr("20000"),
                inr("1000"), LocalDate.of(2026, 10, 13));
        assertThat(progress.status()).isEqualTo(Status.OVERDUE);
        assertThat(progress.monthsRemaining()).isZero();
        assertThat(progress.requiredMonthly()).isEqualTo(inr("30000"));
        assertThat(progress.stillToSaveThisMonth()).isEqualTo(inr("29000"));
    }

    @Test
    void withdrawals_can_make_saved_negative_without_breaking_the_maths() {
        GoalProgress progress = GoalCalculator.compute(inr("12000"), LocalDate.of(2026, 12, 31), inr("1000"),
                inr("-3000"), LocalDate.of(2026, 10, 2));
        // required = (12,000 - 1,000) / 3 = 3,666.6667; still = 3,666.6667 - (-3,000) = 6,666.6667
        assertThat(progress.requiredMonthly()).isEqualTo(inr("3666.6667"));
        assertThat(progress.stillToSaveThisMonth()).isEqualTo(inr("6666.6667"));
        assertThat(progress.remaining()).isEqualTo(inr("14000"));
    }
}
