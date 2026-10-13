package com.centsible.core.safespend;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import com.centsible.core.safespend.SafeToSpendCalculator.Inputs;
import com.centsible.core.safespend.SafeToSpendCalculator.Result;
import com.centsible.core.safespend.SafeToSpendCalculator.Status;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafeToSpendCalculatorTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    /**
     * Today 13 Oct 2026 (31-day month): days remaining = 31 - 13 + 1 = 19.
     * spendable = 85,000 - 10,379.18 (EMI) - 10,000 (MAB reserve) - 15,000 (fixed costs) - 10,000 (goal) = 39,620.82
     * perDay    = 39,620.82 / 19 = 2,085.306315... -> 2085.3063
     */
    @Test
    void per_day_amount_for_the_rest_of_a_31_day_month() {
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 10, 13),
                new Inputs(inr("85000"), inr("10379.18"), inr("10000"), inr("15000"), inr("10000")));
        assertThat(result.daysRemaining()).isEqualTo(19);
        assertThat(result.spendableThisMonth()).isEqualTo(inr("39620.82"));
        assertThat(result.perDay()).isEqualTo(inr("2085.3063"));
        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(result.shortfall()).isFalse();
    }

    @Test
    void negative_result_is_flagged_not_clamped() {
        // 28 Feb 2026 is the last day of a 28-day month: 1 day left. 5,000 - 10,379.18 = -5,379.18 per day.
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 2, 28),
                new Inputs(inr("5000"), inr("10379.18"), inr("0"), inr("0"), inr("0")));
        assertThat(result.daysRemaining()).isEqualTo(1);
        assertThat(result.perDay()).isEqualTo(inr("-5379.18"));
        assertThat(result.status()).isEqualTo(Status.SHORTFALL);
        assertThat(result.shortfall()).isTrue();
    }

    @Test
    void tiny_shortfall_that_rounds_to_zero_per_day_is_still_flagged() {
        // -0.0001 / 29 = -0.00000345 -> 0.0000, but the month total is negative
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2028, 2, 1),
                new Inputs(inr("100.0000"), inr("100.0001"), inr("0"), inr("0"), inr("0")));
        assertThat(result.daysRemaining()).isEqualTo(29);
        assertThat(result.perDay().isZero()).isTrue();
        assertThat(result.status()).isEqualTo(Status.SHORTFALL);
    }

    @Test
    void days_remaining_for_each_month_length() {
        assertThat(SafeToSpendCalculator.daysRemainingIncludingToday(LocalDate.of(2026, 2, 1))).isEqualTo(28);
        assertThat(SafeToSpendCalculator.daysRemainingIncludingToday(LocalDate.of(2028, 2, 1))).isEqualTo(29);
        assertThat(SafeToSpendCalculator.daysRemainingIncludingToday(LocalDate.of(2026, 9, 1))).isEqualTo(30);
        assertThat(SafeToSpendCalculator.daysRemainingIncludingToday(LocalDate.of(2026, 9, 30))).isEqualTo(1);
        assertThat(SafeToSpendCalculator.daysRemainingIncludingToday(LocalDate.of(2026, 12, 1))).isEqualTo(31);
        assertThat(SafeToSpendCalculator.daysRemainingIncludingToday(LocalDate.of(2026, 12, 31))).isEqualTo(1);
    }

    @Test
    void thirty_day_month_first_day() {
        // 30,000.00 / 30 = 1,000 per day
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 9, 1),
                new Inputs(inr("30000.0"), inr("0"), inr("0"), inr("0"), inr("0.00")));
        assertThat(result.perDay()).isEqualTo(inr("1000"));
    }

    @Test
    void zero_balance_gives_zero_status() {
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 9, 10),
                new Inputs(inr("0"), inr("0"), inr("0"), inr("0"), inr("0")));
        assertThat(result.status()).isEqualTo(Status.ZERO);
    }

    @Test
    void negative_available_balance_is_allowed_but_negative_deductions_are_not() {
        Result result = SafeToSpendCalculator.compute(LocalDate.of(2026, 9, 21),
                new Inputs(inr("-1000"), inr("0"), inr("0"), inr("0"), inr("0")));
        // -1,000 / 10 = -100
        assertThat(result.perDay()).isEqualTo(inr("-100"));
        assertThatThrownBy(() -> new Inputs(inr("0"), inr("-1"), inr("0"), inr("0"), inr("0")))
                .isInstanceOf(DomainValidationException.class);
    }
}
