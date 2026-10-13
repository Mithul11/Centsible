package com.centsible.core.loan;

import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The EMI rounding policy: the EMI is rounded up to the paisa so every instalment repays principal, the schedule
 * ends when the balance reaches zero (at most n rows, never a 0.00 instalment), and per-month interest is one
 * HALF_EVEN rounding of {@code balance * annualRate / 1200}.
 *
 * <p>Expected values were cross-checked with an independent reference written with Python's {@code decimal} module
 * (60 significant digits, CEILING for the EMI, ROUND_HALF_EVEN for interest); no floating point anywhere.
 */
class EmiRoundingPolicyTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    private static Money sum(List<ScheduledInstalment> rows, java.util.function.Function<ScheduledInstalment, Money> f) {
        return Money.sum(rows.stream().map(f).toList(), Money.INR);
    }

    /**
     * 1,00,000 at 24% (r = 0.02) for 360 months. g = 1.02^360 = 1,247.56...;
     * EMI = 2,000 * g / (g - 1) = 2,001.6044... -> 2,001.61 (HALF_EVEN would give 2,001.60 and a last instalment of
     * 2,299.95). Row 1: interest 2,000.00, principal 1.61. All 360 rows are needed; the last opens at 1,630.02,
     * interest 1,630.02 * 24 / 1200 = 32.6004 -> 32.60, payment 1,662.62. Total interest 6,20,240.61.
     */
    @Test
    void twenty_four_percent_over_thirty_years_has_no_balloon() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("100000"), new BigDecimal("24"), 360,
                LocalDate.of(2026, 1, 5));
        Money emi = EmiCalculator.emi(inr("100000"), new BigDecimal("24"), 360);

        assertThat(emi).isEqualTo(inr("2001.61"));
        assertThat(rows).hasSize(360);
        assertThat(rows.get(0).interest()).isEqualTo(inr("2000.00"));
        assertThat(rows.get(0).principal()).isEqualTo(inr("1.61"));
        assertThat(rows.get(359).openingBalance()).isEqualTo(inr("1630.02"));
        assertThat(rows.get(359).interest()).isEqualTo(inr("32.60"));
        assertThat(rows.get(359).payment()).isEqualTo(inr("1662.62"));
        assertThat(rows.get(359).payment().isLessThanOrEqualTo(emi)).isTrue();
        assertThat(sum(rows, ScheduledInstalment::interest)).isEqualTo(inr("620240.61"));
        assertThat(sum(rows, ScheduledInstalment::principal)).isEqualTo(inr("100000"));
    }

    /**
     * 1,00,000 at 36% for 480 months: EMI 3,000.0021 -> 3,000.01. Row 1 repays 0.01. The balance reaches zero at row
     * 429 (opening 2,658.83, interest 79.76, payment 2,738.59). Total interest 11,86,742.87.
     */
    @Test
    void thirty_six_percent_over_forty_years_ends_early_without_a_balloon() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("100000"), new BigDecimal("36"), 480,
                LocalDate.of(2026, 1, 5));
        assertThat(rows).hasSize(429);
        assertThat(rows.get(0).principal()).isEqualTo(inr("0.01"));
        assertThat(rows.get(428).openingBalance()).isEqualTo(inr("2658.83"));
        assertThat(rows.get(428).payment()).isEqualTo(inr("2738.59"));
        assertThat(rows.get(428).closingBalance().isZero()).isTrue();
        assertThat(sum(rows, ScheduledInstalment::interest)).isEqualTo(inr("1186742.87"));
        assertThat(sum(rows, ScheduledInstalment::principal)).isEqualTo(inr("100000"));
    }

    /**
     * 1,00,00,000 at 100% for 240 months: EMI 8,33,333.3371... -> 8,33,333.34. The schedule ends at row 233
     * (opening 5,11,933.60, interest 5,11,933.60 / 12 = 42,661.1333 -> 42,661.13, payment 5,54,594.73).
     */
    @Test
    void a_schedule_that_clears_early_stops_at_the_clearing_instalment() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("10000000"), new BigDecimal("100"), 240,
                LocalDate.of(2026, 1, 5));
        assertThat(rows).hasSize(233);
        assertThat(rows.get(232).openingBalance()).isEqualTo(inr("511933.60"));
        assertThat(rows.get(232).interest()).isEqualTo(inr("42661.13"));
        assertThat(rows.get(232).payment()).isEqualTo(inr("554594.73"));
        assertThat(rows.get(232).dueDate()).isEqualTo(LocalDate.of(2045, 5, 5));
        assertThat(sum(rows, ScheduledInstalment::principal)).isEqualTo(inr("10000000"));
    }

    /**
     * Scale does not matter: 10.0 and 10.00 percent, and 1000.0 and 1000.0000 principal, give the same EMI.
     * 1,000 at 10% over 12: r = 1/120; EMI = 87.9158... -> 87.92.
     */
    @Test
    void rounding_up_is_scale_insensitive() {
        Money a = EmiCalculator.emi(inr("1000.0"), new BigDecimal("10.0"), 12);
        Money b = EmiCalculator.emi(inr("1000.0000"), new BigDecimal("10.00"), 12);
        assertThat(a).isEqualTo(b).isEqualTo(inr("87.92"));
    }

    /** An EMI that is already a whole number of paise is not bumped: 1,200 at 0% over 12 is exactly 100.00. */
    @Test
    void an_exact_emi_is_not_rounded_up_further() {
        assertThat(EmiCalculator.emi(inr("1200"), BigDecimal.ZERO, 12)).isEqualTo(inr("100.00"));
        assertThat(EmiCalculator.schedule(inr("1200"), BigDecimal.ZERO, 12, LocalDate.of(2026, 2, 28)))
                .hasSize(12)
                .allSatisfy(row -> assertThat(row.payment()).isEqualTo(inr("100.00")));
    }
}
