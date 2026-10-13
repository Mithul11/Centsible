package com.centsible.core.goal;

import com.centsible.core.goal.GoalCalculator.GoalProgress;
import com.centsible.core.goal.GoalCalculator.Status;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class GoalCalculatorEdgeCaseTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    /**
     * Target 10,000 due today (13 Oct 2026): monthsRemaining = 1 (October), not overdue.
     * requiredMonthly = (10,000 - 4,000) / 1 = 6,000; stillToSave = 6,000 - 1,000 = 5,000.
     */
    @Test
    void target_date_today_is_one_month_not_overdue() {
        GoalProgress progress = GoalCalculator.compute(inr("10000"), LocalDate.of(2026, 10, 13), inr("4000"),
                inr("1000"), LocalDate.of(2026, 10, 13));
        assertThat(progress.monthsRemaining()).isEqualTo(1);
        assertThat(progress.status()).isEqualTo(Status.IN_PROGRESS);
        assertThat(progress.requiredMonthly()).isEqualTo(inr("6000"));
        assertThat(progress.stillToSaveThisMonth()).isEqualTo(inr("5000"));
    }

    @Test
    void target_on_the_last_day_of_the_previous_month_is_overdue_on_the_first() {
        // today 1 Nov, target 31 Oct: 0 months; whole outstanding 7,500 required now
        GoalProgress progress = GoalCalculator.compute(inr("10000"), LocalDate.of(2026, 10, 31), inr("2500"),
                inr("0"), LocalDate.of(2026, 11, 1));
        assertThat(progress.monthsRemaining()).isZero();
        assertThat(progress.status()).isEqualTo(Status.OVERDUE);
        assertThat(progress.requiredMonthly()).isEqualTo(inr("7500"));
        assertThat(progress.stillToSaveThisMonth()).isEqualTo(inr("7500"));
    }

    @Test
    void overdue_goal_one_paisa_short() {
        // outstanding at month start 30,000; 29,999.99 contributed this month: 0.01 left and 0.01 still to save
        GoalProgress progress = GoalCalculator.compute(inr("50000"), LocalDate.of(2026, 9, 30), inr("20000"),
                inr("29999.99"), LocalDate.of(2026, 10, 13));
        assertThat(progress.status()).isEqualTo(Status.OVERDUE);
        assertThat(progress.remaining()).isEqualTo(inr("0.01"));
        assertThat(progress.stillToSaveThisMonth()).isEqualTo(inr("0.01"));
        assertThat(progress.percentSaved()).isEqualByComparingTo("100.00");
    }

    @Test
    void contributing_exactly_the_requirement_leaves_zero() {
        // (60,000 - 0) / 6 = 10,000 required, 10,000 contributed
        GoalProgress progress = GoalCalculator.compute(inr("60000"), LocalDate.of(2027, 3, 1), inr("0"),
                inr("10000.0000"), LocalDate.of(2026, 10, 31));
        assertThat(progress.monthsRemaining()).isEqualTo(6);
        assertThat(progress.stillToSaveThisMonth().isZero()).isTrue();
        assertThat(progress.status()).isEqualTo(Status.IN_PROGRESS);
    }

    @Test
    void required_monthly_rounds_half_even() {
        // 1.0001 over Oct + Nov = 0.50005 -> 0.5000 (the kept 0 is even); 1.0003 / 2 = 0.50015 -> 0.5002
        assertThat(GoalCalculator.compute(inr("1.0001"), LocalDate.of(2026, 11, 30), inr("0"), inr("0"),
                LocalDate.of(2026, 10, 13)).requiredMonthly()).isEqualTo(inr("0.5000"));
        assertThat(GoalCalculator.compute(inr("1.0003"), LocalDate.of(2026, 11, 30), inr("0"), inr("0"),
                LocalDate.of(2026, 10, 13)).requiredMonthly()).isEqualTo(inr("0.5002"));
    }

    @Test
    void ten_year_goal_counts_121_months() {
        // Oct 2026 .. Oct 2036 inclusive = 10 x 12 + 1 = 121; 12,10,000 / 121 = 10,000
        GoalProgress progress = GoalCalculator.compute(inr("1210000"), LocalDate.of(2036, 10, 1), inr("0"), inr("0"),
                LocalDate.of(2026, 10, 13));
        assertThat(progress.monthsRemaining()).isEqualTo(121);
        assertThat(progress.requiredMonthly()).isEqualTo(inr("10000"));
    }

    @Test
    void a_withdrawal_below_zero_saved_gives_a_negative_percentage() {
        // saved = -3,000; percent = -3,000 * 100 / 12,000 = -25.00; remaining = 15,000
        GoalProgress progress = GoalCalculator.compute(inr("12000"), LocalDate.of(2026, 12, 31), inr("0"),
                inr("-3000"), LocalDate.of(2026, 10, 13));
        assertThat(progress.percentSaved()).isEqualByComparingTo("-25.00");
        assertThat(progress.remaining()).isEqualTo(inr("15000"));
    }

    @Test
    void reaching_the_target_exactly_before_the_month_is_achieved() {
        GoalProgress progress = GoalCalculator.compute(inr("50000"), LocalDate.of(2027, 1, 1), inr("50000.00"),
                inr("0"), LocalDate.of(2026, 10, 13));
        assertThat(progress.status()).isEqualTo(Status.ACHIEVED);
        assertThat(progress.stillToSaveThisMonth().isZero()).isTrue();
    }

    /**
     * BUG: "still to save this month" can exceed what is left to reach the goal, so safe-to-spend holds back more
     * than the goal needs.
     *
     * <p>Target 50,000 by 31 Mar 2027; today 13 Oct 2026. 60,000 saved before October (goal over-funded), then a
     * 15,000 withdrawal in October.
     * saved = 60,000 - 15,000 = 45,000; remaining = 50,000 - 45,000 = 5,000.
     * outstandingAtMonthStart = max(50,000 - 60,000, 0) = 0, so requiredMonthly = 0 / 6 = 0, and
     * stillToSaveThisMonth = max(0 - (-15,000), 0) = 15,000 &gt; remaining 5,000.
     * Expected: never more than the 5,000 that completes the goal.
     */
    @Test
    void still_to_save_this_month_never_exceeds_what_remains_to_reach_the_target() {
        GoalProgress progress = GoalCalculator.compute(inr("50000"), LocalDate.of(2027, 3, 31), inr("60000"),
                inr("-15000"), LocalDate.of(2026, 10, 13));
        assertThat(progress.remaining()).isEqualTo(inr("5000"));
        assertThat(progress.status()).isEqualTo(Status.IN_PROGRESS);
        assertThat(progress.stillToSaveThisMonth().isLessThanOrEqualTo(progress.remaining()))
                .as("still to save %s, remaining %s", progress.stillToSaveThisMonth(), progress.remaining())
                .isTrue();
    }
}
