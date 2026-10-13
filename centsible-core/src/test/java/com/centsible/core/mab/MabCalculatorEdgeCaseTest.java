package com.centsible.core.mab;

import com.centsible.core.mab.MabCalculator.DailyClosing;
import com.centsible.core.mab.MabCalculator.MabResult;
import com.centsible.core.mab.MabCalculator.Status;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** MAB boundaries not covered by {@link MabCalculatorTest}. All divisions are 4 decimals, HALF_EVEN. */
class MabCalculatorEdgeCaseTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    /**
     * Account opened mid-month: November 2026 (30 days), required 10,000. No balance before the 16th (the ledger
     * reports an opening balance of 0), 50,000 deposited on 16 Nov. Today 20 Nov: days 1..19 are closed.
     * Days before the account existed count as zero balances, as implemented.
     * sum              = 15 x 0 + 4 x 50,000 = 200,000
     * currentAverage   = 200,000 / 19 = 10,526.315789... -> 10526.3158
     * daysRemaining    = 30 - 19 = 11
     * requiredDaily    = (10,000 x 30 - 200,000) / 11 = 100,000 / 11 = 9,090.909090... -> 9090.9091
     * projectedAverage = (200,000 + 50,000 x 11) / 30 = 750,000 / 30 = 25,000
     * 50,000 >= 9,090.9091: ON_TRACK.
     */
    @Test
    void account_opened_mid_month_counts_earlier_days_as_zero() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 11), LocalDate.of(2026, 11, 20), inr("0"),
                Map.of(LocalDate.of(2026, 11, 16), inr("50000")), inr("10000"));

        assertThat(result.daysInMonth()).isEqualTo(30);
        assertThat(result.closedDays()).isEqualTo(19);
        assertThat(result.daysRemaining()).isEqualTo(11);
        assertThat(result.sumOfClosingBalancesSoFar()).isEqualTo(inr("200000"));
        assertThat(result.currentAverage()).isEqualTo(inr("10526.3158"));
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("9090.9091"));
        assertThat(result.projectedAverage()).isEqualTo(inr("25000"));
        assertThat(result.status()).isEqualTo(Status.ON_TRACK);
        assertThat(result.shortfallToday().isZero()).isTrue();
        assertThat(result.dailyClosings().get(14)).isEqualTo(new DailyClosing(LocalDate.of(2026, 11, 15), inr("0"), true));
        assertThat(result.dailyClosings().get(15)).isEqualTo(new DailyClosing(LocalDate.of(2026, 11, 16), inr("50000"), true));
    }

    /**
     * Last day of February 2026 (28 days), opening 5,000 and no entries, required 10,000.
     * Closed days 1..27: 27 x 5,000 = 135,000. requiredDaily = (280,000 - 135,000) / 1 = 145,000.
     * shortfall = 145,000 - 5,000 = 140,000. projected = (135,000 + 5,000) / 28 = 5,000.
     */
    @Test
    void last_day_of_february_2026_needs_the_whole_gap_in_one_day() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 2), LocalDate.of(2026, 2, 28), inr("5000"),
                Map.of(), inr("10000"));
        assertThat(result.closedDays()).isEqualTo(27);
        assertThat(result.daysRemaining()).isEqualTo(1);
        assertThat(result.sumOfClosingBalancesSoFar()).isEqualTo(inr("135000"));
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("145000"));
        assertThat(result.shortfallToday()).isEqualTo(inr("140000"));
        assertThat(result.projectedAverage()).isEqualTo(inr("5000"));
        assertThat(result.currentAverage()).isEqualTo(inr("5000"));
        assertThat(result.status()).isEqualTo(Status.AT_RISK);
    }

    /**
     * Last day of leap February 2028 (29 days), 10,000 held all month, required 10,000.
     * Closed 1..28 = 280,000; requiredDaily = (290,000 - 280,000) / 1 = 10,000 = current balance: ON_TRACK (inclusive).
     */
    @Test
    void last_day_of_leap_february_with_the_balance_exactly_at_the_required_level() {
        MabResult result = MabCalculator.compute(YearMonth.of(2028, 2), LocalDate.of(2028, 2, 29), inr("10000"),
                Map.of(), inr("10000"));
        assertThat(result.daysInMonth()).isEqualTo(29);
        assertThat(result.closedDays()).isEqualTo(28);
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("10000"));
        assertThat(result.status()).isEqualTo(Status.ON_TRACK);
        assertThat(result.shortfallToday().isZero()).isTrue();
    }

    /**
     * April 2026 (30 days), opening 0, +2,000 on 16 Apr, viewed on 1 May (month over).
     * sum = 15 x 2,000 = 30,000; average = 30,000 / 30 = 1,000.
     * Required 1,000 -> MET (inclusive); required 1,000.0001 -> MISSED.
     */
    @Test
    void month_over_with_the_average_exactly_at_the_requirement() {
        Map<LocalDate, Money> changes = Map.of(LocalDate.of(2026, 4, 16), inr("2000"));
        MabResult met = MabCalculator.compute(YearMonth.of(2026, 4), LocalDate.of(2026, 5, 1), inr("0"), changes,
                inr("1000"));
        assertThat(met.closedDays()).isEqualTo(30);
        assertThat(met.daysRemaining()).isZero();
        assertThat(met.currentAverage()).isEqualTo(inr("1000"));
        assertThat(met.projectedAverage()).isEqualTo(inr("1000"));
        assertThat(met.requiredDailyBalance()).isNull();
        assertThat(met.shortfallToday().isZero()).isTrue();
        assertThat(met.status()).isEqualTo(Status.MET);
        assertThat(met.dailyClosings()).hasSize(30).allSatisfy(day -> assertThat(day.isFinal()).isTrue());

        MabResult missed = MabCalculator.compute(YearMonth.of(2026, 4), LocalDate.of(2026, 5, 1), inr("0"), changes,
                inr("1000.0001"));
        assertThat(missed.status()).isEqualTo(Status.MISSED);
    }

    @Test
    void month_over_for_leap_february_closes_all_29_days() {
        MabResult result = MabCalculator.compute(YearMonth.of(2028, 2), LocalDate.of(2028, 6, 15), inr("2900"),
                Map.of(LocalDate.of(2028, 3, 1), inr("-2900")), inr("2900"));
        assertThat(result.closedDays()).isEqualTo(29);
        assertThat(result.dailyClosings()).hasSize(29);
        assertThat(result.currentBalance()).isEqualTo(inr("2900"));
        assertThat(result.status()).isEqualTo(Status.MET);
    }

    @Test
    void zero_requirement_with_a_zero_balance_is_already_secured() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 1), LocalDate.of(2026, 1, 1), inr("0"), Map.of(),
                inr("0"));
        assertThat(result.status()).isEqualTo(Status.ALREADY_SECURED);
        assertThat(result.requiredDailyBalance().isZero()).isTrue();
    }

    /**
     * A zero requirement still needs a non-negative average. January 2026 (31 days), overdrawn at -3,000 since the
     * start, today 2 Jan: sum = -3,000; requiredDaily = (0 x 31 - (-3,000)) / 30 = 100; shortfall = 100 - (-3,000)
     * = 3,100.
     */
    @Test
    void zero_requirement_with_an_overdrawn_account_is_at_risk() {
        MabResult result = MabCalculator.compute(YearMonth.of(2026, 1), LocalDate.of(2026, 1, 2), inr("-3000"),
                Map.of(), inr("0"));
        assertThat(result.requiredDailyBalance()).isEqualTo(inr("100"));
        assertThat(result.shortfallToday()).isEqualTo(inr("3100"));
        assertThat(result.status()).isEqualTo(Status.AT_RISK);
    }

    /**
     * September 2026 (30 days), today 29 Sep: 28 closed days, 2 remaining. Required 1,000; 1,000 held each day except
     * a small debit on 28 Sep.
     * Debit 0.0003: sum = 27 x 1,000 + 999.9997 = 27,999.9997; required = (30,000 - 27,999.9997) / 2 = 2,000.0003 / 2
     *   = 1,000.00015 -> 1000.0002 (HALF_EVEN, the kept 1 is odd). Shortfall = 1,000.0002 - 999.9997 = 0.0005.
     * Debit 0.0001: required = 2,000.0001 / 2 = 1,000.00005 -> 1000.0000 (the kept 0 is even). Shortfall 0.0001.
     */
    @Test
    void required_daily_balance_rounds_half_even() {
        MabResult up = MabCalculator.compute(YearMonth.of(2026, 9), LocalDate.of(2026, 9, 29), inr("1000"),
                Map.of(LocalDate.of(2026, 9, 28), inr("-0.0003")), inr("1000"));
        assertThat(up.daysRemaining()).isEqualTo(2);
        assertThat(up.requiredDailyBalance()).isEqualTo(inr("1000.0002"));
        assertThat(up.shortfallToday()).isEqualTo(inr("0.0005"));

        MabResult even = MabCalculator.compute(YearMonth.of(2026, 9), LocalDate.of(2026, 9, 29), inr("1000"),
                Map.of(LocalDate.of(2026, 9, 28), inr("-0.0001")), inr("1000"));
        assertThat(even.requiredDailyBalance()).isEqualTo(inr("1000.0000"));
        assertThat(even.shortfallToday()).isEqualTo(inr("0.0001"));
        assertThat(even.status()).isEqualTo(Status.AT_RISK);
    }

    @Test
    void every_month_length_on_its_second_day() {
        // one closed day, so daysRemaining = daysInMonth - 1
        assertThat(MabCalculator.compute(YearMonth.of(2026, 2), LocalDate.of(2026, 2, 2), inr("1"), Map.of(), inr("1"))
                .daysRemaining()).isEqualTo(27);
        assertThat(MabCalculator.compute(YearMonth.of(2028, 2), LocalDate.of(2028, 2, 2), inr("1"), Map.of(), inr("1"))
                .daysRemaining()).isEqualTo(28);
        assertThat(MabCalculator.compute(YearMonth.of(2026, 6), LocalDate.of(2026, 6, 2), inr("1"), Map.of(), inr("1"))
                .daysRemaining()).isEqualTo(29);
        assertThat(MabCalculator.compute(YearMonth.of(2026, 7), LocalDate.of(2026, 7, 2), inr("1"), Map.of(), inr("1"))
                .daysRemaining()).isEqualTo(30);
    }
}
