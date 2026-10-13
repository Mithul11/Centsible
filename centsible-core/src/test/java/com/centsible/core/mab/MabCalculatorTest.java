package com.centsible.core.mab;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.mab.MabCalculator.DailyClosing;
import com.centsible.core.mab.MabCalculator.MabResult;
import com.centsible.core.mab.MabCalculator.Status;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MabCalculatorTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    /**
     * February 2026 (28 days), required MAB 10,000. Closing balance on 31 Jan = 8,000.
     * 3 Feb +5,000 -> 13,000; 10 Feb -6,000 -> 7,000. Today = 15 Feb, so days 1..14 are closed.
     * Closing balances: 1-2 Feb 8,000 (x2 = 16,000, 2 Feb carried forward); 3-9 Feb 13,000 (x7 = 91,000);
     * 10-14 Feb 7,000 (x5 = 35,000). Sum so far = 142,000.
     * currentAverage   = 142,000 / 14 = 10,142.857142... -> 10142.8571
     * daysRemaining    = 28 - 14 = 14 (15 Feb counts as remaining)
     * requiredDaily    = (10,000 * 28 - 142,000) / 14 = 138,000 / 14 = 9,857.142857... -> 9857.1429
     * projectedAverage = (142,000 + 7,000 * 14) / 28 = 240,000 / 28 = 8,571.428571... -> 8571.4286
     * Current balance 7,000 < 9,857.1429: AT_RISK, shortfall 2,857.1429.
     */
    @Test
    void february_2026_with_carry_forward_days_is_at_risk() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 2), LocalDate.of(2026, 2, 15), inr("8000"),
                Map.of(LocalDate.of(2026, 2, 3), inr("5000"), LocalDate.of(2026, 2, 10), inr("-6000")), inr("10000"));

        assertThat(result.daysInMonth()).isEqualTo(28);
        assertThat(result.closedDays()).isEqualTo(14);
        assertThat(result.daysRemaining()).isEqualTo(14);
        assertThat(result.sumOfClosingBalancesSoFar()).isEqualTo(inr("142000"));
        assertThat(result.currentAverage()).isEqualTo(inr("10142.8571"));
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("9857.1429"));
        assertThat(result.projectedAverage()).isEqualTo(inr("8571.4286"));
        assertThat(result.currentBalance()).isEqualTo(inr("7000"));
        assertThat(result.status()).isEqualTo(Status.AT_RISK);
        assertThat(result.shortfallToday()).isEqualTo(inr("2857.1429"));
        assertThat(result.dailyClosings()).hasSize(15);
        assertThat(result.dailyClosings().get(1)).isEqualTo(new DailyClosing(LocalDate.of(2026, 2, 2), inr("8000"), true));
        assertThat(result.dailyClosings().get(8).balance()).isEqualTo(inr("13000"));
        assertThat(result.dailyClosings().get(14)).isEqualTo(new DailyClosing(LocalDate.of(2026, 2, 15), inr("7000"), false));
    }

    /**
     * October 2026 (31 days), last day. Required 15,000. Opening 25,000; 10 Oct -15,000 -> 10,000; 20 Oct +2,500 -> 12,500.
     * Closed days 1..30: 25,000 x 9 + 10,000 x 10 + 12,500 x 11 = 225,000 + 100,000 + 137,500 = 462,500.
     * requiredDaily = (15,000 * 31 - 462,500) / 1 = 2,500. currentAverage = 462,500 / 30 = 15,416.6667.
     * projected = (462,500 + 12,500) / 31 = 15,322.580645... -> 15322.5806.
     */
    @Test
    void last_day_of_a_31_day_month_has_one_remaining_day() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 10), LocalDate.of(2026, 10, 31), inr("25000"),
                Map.of(LocalDate.of(2026, 10, 10), inr("-15000"), LocalDate.of(2026, 10, 20), inr("2500")),
                inr("15000"));
        assertThat(result.daysInMonth()).isEqualTo(31);
        assertThat(result.daysRemaining()).isEqualTo(1);
        assertThat(result.sumOfClosingBalancesSoFar()).isEqualTo(inr("462500"));
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("2500"));
        assertThat(result.currentAverage()).isEqualTo(inr("15416.6667"));
        assertThat(result.projectedAverage()).isEqualTo(inr("15322.5806"));
        assertThat(result.status()).isEqualTo(Status.ON_TRACK);
    }

    @Test
    void first_day_of_month_requires_the_mab_itself_every_day() {
        // No closed days: required = (12,000 * 30 - 0) / 30 = 12,000. September 2026 has 30 days.
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 9), LocalDate.of(2026, 9, 1), inr("11000"),
                Map.of(LocalDate.of(2026, 9, 1), inr("2000")), inr("12000"));
        assertThat(result.daysInMonth()).isEqualTo(30);
        assertThat(result.closedDays()).isZero();
        assertThat(result.daysRemaining()).isEqualTo(30);
        assertThat(result.currentAverage()).isNull();
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("12000"));
        assertThat(result.currentBalance()).isEqualTo(inr("13000"));
        // projected = (0 + 13,000 * 30) / 30 = 13,000
        assertThat(result.projectedAverage()).isEqualTo(inr("13000"));
        assertThat(result.status()).isEqualTo(Status.ON_TRACK);
    }

    @Test
    void leap_february_2028_already_secured() {
        // 29 days, required 5,000. 20,000 for 24 closed days = 480,000 >= 5,000 * 29 = 145,000.
        MabResult result = MabCalculator.compute(YearMonth.of(2028, 2), LocalDate.of(2028, 2, 25), inr("20000"),
                Map.of(), inr("5000"));
        assertThat(result.daysInMonth()).isEqualTo(29);
        assertThat(result.daysRemaining()).isEqualTo(5);
        assertThat(result.status()).isEqualTo(Status.ALREADY_SECURED);
        assertThat(result.requiredDailyBalance().isZero()).isTrue();
        assertThat(result.shortfallToday().isZero()).isTrue();
    }

    @Test
    void exactly_met_numerator_of_zero_counts_as_secured() {
        // 30-day April, required 1,000; 10,000 for 3 closed days = 30,000 = 1,000 * 30.
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 4), LocalDate.of(2026, 4, 4), inr("10000"),
                Map.of(), inr("1000"));
        assertThat(result.status()).isEqualTo(Status.ALREADY_SECURED);
    }

    /**
     * April 2026 (30 days), required 1,000, opening 0. 2 Apr -500 -> -500 (overdrawn); 3 Apr +2,000 -> 1,500.
     * Today 4 Apr: closed 1..3 = 0 - 500 + 1,500 = 1,000. required = (30,000 - 1,000) / 27 = 1,074.074074 -> 1074.0741.
     */
    @Test
    void zero_and_negative_balances_in_a_30_day_month() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 4), LocalDate.of(2026, 4, 4), inr("0"),
                Map.of(LocalDate.of(2026, 4, 2), inr("-500"), LocalDate.of(2026, 4, 3), inr("2000")), inr("1000"));
        assertThat(result.sumOfClosingBalancesSoFar()).isEqualTo(inr("1000"));
        assertThat(result.currentAverage()).isEqualTo(inr("333.3333"));
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("1074.0741"));
        assertThat(result.projectedAverage()).isEqualTo(inr("1383.3333"));
        assertThat(result.status()).isEqualTo(Status.ON_TRACK);
    }

    @Test
    void negative_current_balance_is_at_risk_with_shortfall_above_the_required_balance() {
        // 31-day January, required 2,000; opening -1,000 and nothing else. Today 1 Jan: required 2,000.
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 1), LocalDate.of(2026, 1, 1), inr("-1000"),
                Map.of(), inr("2000"));
        assertThat(result.status()).isEqualTo(Status.AT_RISK);
        assertThat(result.shortfallToday()).isEqualTo(inr("3000"));
        assertThat(result.projectedAverage()).isEqualTo(inr("-1000"));
    }

    @Test
    void past_month_has_no_remaining_days_and_reports_met_or_missed() {
        // March 2026, 31 days at 9,999.99 average vs required 10,000 -> MISSED; vs 9,999.99 -> MET.
        MabResult missed = MabCalculator.compute(YearMonth.of(2026, 3), LocalDate.of(2026, 4, 1), inr("9999.99"),
                Map.of(), inr("10000"));
        assertThat(missed.daysRemaining()).isZero();
        assertThat(missed.closedDays()).isEqualTo(31);
        assertThat(missed.requiredDailyBalance()).isNull();
        assertThat(missed.currentAverage()).isEqualTo(inr("9999.99"));
        assertThat(missed.status()).isEqualTo(Status.MISSED);

        MabResult met = MabCalculator.compute(YearMonth.of(2026, 3), LocalDate.of(2026, 5, 20), inr("9999.99"),
                Map.of(LocalDate.of(2026, 4, 2), inr("-9999.99")), inr("9999.990"));
        assertThat(met.status()).isEqualTo(Status.MET);
        assertThat(met.dailyClosings()).hasSize(31);
    }

    @Test
    void entries_after_today_are_ignored() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 2), LocalDate.of(2026, 2, 10), inr("1000"),
                Map.of(LocalDate.of(2026, 2, 20), inr("50000")), inr("1000"));
        assertThat(result.currentBalance()).isEqualTo(inr("1000"));
    }

    @Test
    void scale_differences_do_not_change_the_result() {
        MabResult a = MabCalculator.compute(YearMonth.of(2026, 2), LocalDate.of(2026, 2, 15), inr("8000.0"),
                Map.of(LocalDate.of(2026, 2, 3), inr("5000.00")), inr("10000.0000"));
        MabResult b = MabCalculator.compute(YearMonth.of(2026, 2), LocalDate.of(2026, 2, 15), inr("8000"),
                Map.of(LocalDate.of(2026, 2, 3), inr("5000")), inr("10000"));
        assertThat(a.requiredDailyBalance()).isEqualTo(b.requiredDailyBalance());
        assertThat(a.requiredDailyBalance().hashCode()).isEqualTo(b.requiredDailyBalance().hashCode());
    }

    @Test
    void rejects_future_months_and_negative_requirements() {
        assertThatThrownBy(() -> MabCalculator.compute(YearMonth.of(2026, 11), LocalDate.of(2026, 10, 31), inr("0"),
                Map.of(), inr("1000"))).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> MabCalculator.compute(YearMonth.of(2026, 10), LocalDate.of(2026, 10, 31), inr("0"),
                Map.of(), inr("-1"))).isInstanceOf(DomainValidationException.class);
    }
}
