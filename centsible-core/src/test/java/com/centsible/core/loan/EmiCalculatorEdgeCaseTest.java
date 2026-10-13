package com.centsible.core.loan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Edge cases for {@link EmiCalculator} that the reference tests in {@link EmiCalculatorTest} do not cover.
 *
 * <p>Expected values are worked by hand in the comments. The large cases were also cross-checked with an
 * independent reference written with Python's {@code decimal} module (34 significant digits, ROUND_HALF_EVEN, the
 * same rules as the Javadoc of {@link EmiCalculator}); no floating point was used anywhere.
 */
class EmiCalculatorEdgeCaseTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    private static Money sum(List<ScheduledInstalment> rows, java.util.function.Function<ScheduledInstalment, Money> f) {
        return Money.sum(rows.stream().map(f).toList(), Money.INR);
    }

    /** payment = principal + interest; closing = opening - principal; next opening = this closing; nothing negative. */
    private static void assertRowsAreConsistent(List<ScheduledInstalment> rows, Money principal) {
        Money expectedOpening = principal;
        for (ScheduledInstalment row : rows) {
            assertThat(row.openingBalance()).as("opening of %d", row.number()).isEqualTo(expectedOpening);
            assertThat(row.payment()).as("payment of %d", row.number()).isEqualTo(row.principal().plus(row.interest()));
            assertThat(row.closingBalance()).as("closing of %d", row.number())
                    .isEqualTo(row.openingBalance().minus(row.principal()));
            assertThat(row.principal().isNegative()).as("principal of %d", row.number()).isFalse();
            assertThat(row.interest().isNegative()).as("interest of %d", row.number()).isFalse();
            assertThat(row.closingBalance().isNegative()).as("closing of %d", row.number()).isFalse();
            expectedOpening = row.closingBalance();
        }
        assertThat(rows.get(rows.size() - 1).closingBalance().isZero()).isTrue();
        assertThat(sum(rows, ScheduledInstalment::principal)).isEqualTo(principal);
    }

    // ------------------------------------------------------------------ tenure extremes

    @Test
    void one_month_zero_interest_loan_is_a_single_payment_of_the_principal() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("25000.50"), BigDecimal.ZERO, 1,
                LocalDate.of(2026, 12, 31));
        assertThat(EmiCalculator.emi(inr("25000.50"), BigDecimal.ZERO, 1)).isEqualTo(inr("25000.50"));
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.number()).isEqualTo(1);
            assertThat(row.dueDate()).isEqualTo(LocalDate.of(2026, 12, 31));
            assertThat(row.payment()).isEqualTo(inr("25000.50"));
            assertThat(row.interest().isZero()).isTrue();
        });
    }

    /**
     * P = 10,000, 60% p.a. (r = 60 / 1200 = 0.05 exactly), n = 2.
     * (1.05)^2 = 1.1025
     * EMI = 10,000 * 0.05 * 1.1025 / (1.1025 - 1) = 551.25 / 0.1025 = 5,378.04878... -> 5,378.05
     * Row 1: interest = 10,000 * 0.05 = 500.00; principal = 5,378.05 - 500.00 = 4,878.05; closing = 5,121.95
     * Row 2: interest = 5,121.95 * 0.05 = 256.0975 -> 256.10 (HALF_EVEN, 0.0075 is above half);
     *        principal = 5,121.95 (the last row takes the balance); payment = 5,378.05
     * Principal: 4,878.05 + 5,121.95 = 10,000.00. Interest: 500.00 + 256.10 = 756.10.
     */
    @Test
    void two_month_loan_at_a_high_exact_rate() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("10000"), new BigDecimal("60"), 2,
                LocalDate.of(2026, 1, 15));

        assertThat(EmiCalculator.emi(inr("10000"), new BigDecimal("60"), 2)).isEqualTo(inr("5378.05"));
        assertThat(rows).extracting(ScheduledInstalment::interest).containsExactly(inr("500.00"), inr("256.10"));
        assertThat(rows).extracting(ScheduledInstalment::principal).containsExactly(inr("4878.05"), inr("5121.95"));
        assertThat(rows).extracting(ScheduledInstalment::payment).containsExactly(inr("5378.05"), inr("5378.05"));
        assertThat(sum(rows, ScheduledInstalment::interest)).isEqualTo(inr("756.10"));
        assertRowsAreConsistent(rows, inr("10000"));
    }

    /**
     * The maximum tenure, 600 months, at 9%: EMI 3,792.85 and total interest 17,75,686.69 (reference
     * implementation). Row 1: interest 3,750.00, principal 42.85. Row 2: 499,957.15 * 0.0075 = 3,749.678625 -> 3,749.68,
     * principal 43.17. The last row opens at 3,741.48: interest 28.06110 -> 28.06, payment 3,769.54.
     * The 600th due date is 599 months after the first.
     */
    @Test
    void six_hundred_month_tenure_amortizes_exactly() {
        Money principal = inr("500000");
        List<ScheduledInstalment> rows = EmiCalculator.schedule(principal, new BigDecimal("9"), 600,
                LocalDate.of(2026, 1, 31));

        assertThat(rows).hasSize(600);
        assertThat(rows.get(0).payment()).isEqualTo(inr("3792.85"));
        assertThat(rows.get(0).principal()).isEqualTo(inr("42.85"));
        assertThat(rows.get(1).interest()).isEqualTo(inr("3749.68"));
        assertThat(rows.get(1).principal()).isEqualTo(inr("43.17"));
        assertThat(rows.get(599).openingBalance()).isEqualTo(inr("3741.48"));
        assertThat(rows.get(599).interest()).isEqualTo(inr("28.06"));
        assertThat(rows.get(599).payment()).isEqualTo(inr("3769.54"));
        assertThat(rows.get(599).dueDate()).isEqualTo(LocalDate.of(2075, 12, 31));
        assertThat(sum(rows, ScheduledInstalment::interest)).isEqualTo(inr("1775686.69"));
        for (int k = 0; k < 599; k++) {
            assertThat(rows.get(k).payment()).as("row %d", k + 1).isEqualTo(inr("3792.85"));
        }
        assertRowsAreConsistent(rows, principal);
    }

    // ------------------------------------------------------------------ principal extremes

    @Test
    void one_paisa_one_month_loan() {
        // interest = 0.01 * 12 / 1200 = 0.0001 -> 0.00; EMI = 0.01 * 0.01 * 1.01 / 0.01 = 0.0101 -> 0.02 (rounded up).
        // The single (last) row pays the balance plus its interest: 0.01 + 0.00 = 0.01.
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("0.01"), new BigDecimal("12"), 1,
                LocalDate.of(2026, 3, 1));
        assertThat(EmiCalculator.emi(inr("0.01"), new BigDecimal("12"), 1)).isEqualTo(inr("0.02"));
        assertThat(rows.get(0).payment()).isEqualTo(inr("0.01"));
        assertThat(rows.get(0).interest().isZero()).isTrue();
        assertRowsAreConsistent(rows, inr("0.01"));
    }

    @Test
    void one_paisa_over_three_months_at_zero_percent_is_repaid_by_the_first_row() {
        // EMI = 0.01 / 3 = 0.00333... -> 0.01 (rounded up); row 1 repays the whole 0.01 and the schedule ends there
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("0.01"), BigDecimal.ZERO, 3,
                LocalDate.of(2026, 3, 1));
        assertThat(EmiCalculator.emi(inr("0.01"), BigDecimal.ZERO, 3)).isEqualTo(inr("0.01"));
        assertThat(rows).extracting(ScheduledInstalment::principal).containsExactly(inr("0.01"));
        assertRowsAreConsistent(rows, inr("0.01"));
    }

    /**
     * 9,99,99,99,99,999.99 (just under the API's 10^12 cap) at 0% over 600 months.
     * EMI = 999,999,999,999.99 / 600 = 1,666,666,666.66665 -> 1,666,666,666.67 (HALF_EVEN; the dropped 665 is above half)
     * Rows 1..599: 599 * 1,666,666,666.67 = 998,333,333,335.33
     * Row 600: 999,999,999,999.99 - 998,333,333,335.33 = 1,666,666,664.66
     */
    @Test
    void principal_just_under_the_api_cap_at_zero_percent_over_the_maximum_tenure() {
        Money principal = inr("999999999999.99");
        List<ScheduledInstalment> rows = EmiCalculator.schedule(principal, BigDecimal.ZERO, 600,
                LocalDate.of(2026, 1, 1));
        assertThat(EmiCalculator.emi(principal, BigDecimal.ZERO, 600)).isEqualTo(inr("1666666666.67"));
        assertThat(rows.get(598).principal()).isEqualTo(inr("1666666666.67"));
        assertThat(rows.get(599).principal()).isEqualTo(inr("1666666664.66"));
        assertRowsAreConsistent(rows, principal);
    }

    /**
     * 9,99,99,99,99,999.99 at the lowest non-zero rate, 0.0001% (r = 0.0001 / 1200), for one month.
     * interest = 999,999,999,999.99 * 0.0001 / 1200 = 83,333.33333... -> 83,333.33
     * payment = 999,999,999,999.99 + 83,333.33 = 1,000,000,083,333.32 (still far below the 10^15 storage limit)
     */
    @Test
    void principal_just_under_the_api_cap_at_the_smallest_rate() {
        Money principal = inr("999999999999.99");
        List<ScheduledInstalment> rows = EmiCalculator.schedule(principal, new BigDecimal("0.0001"), 1,
                LocalDate.of(2026, 1, 1));
        assertThat(rows.get(0).interest()).isEqualTo(inr("83333.33"));
        assertThat(rows.get(0).payment()).isEqualTo(inr("1000000083333.32"));
        assertRowsAreConsistent(rows, principal);
    }

    // ------------------------------------------------------------------ rate extremes

    @Test
    void the_maximum_rate_of_100_percent_is_accepted() {
        // r = 100 / 1200 = 0.0833... (non-terminating); one month: interest = 12,000 / 12 = 1,000.00
        assertThat(EmiCalculator.monthlyRate(new BigDecimal("100")))
                .isEqualByComparingTo("0.08333333333333333333333333333333333");
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("12000"), new BigDecimal("100"), 1,
                LocalDate.of(2026, 1, 1));
        assertThat(rows.get(0).interest()).isEqualTo(inr("1000.00"));
        assertThat(rows.get(0).payment()).isEqualTo(inr("13000.00"));
    }

    /**
     * Reference: EMI 13,499.58. Row 1: interest 1,00,000 / 12 = 8,333.333... -> 8,333.33, principal 5,166.25,
     * closing 94,833.75. Row 2: 94,833.75 / 12 = 7,902.8125 -> 7,902.81, principal 5,596.77, closing 89,236.98.
     * Rows from 3 on are not pinned here: row 3's interest is an exact half-paisa tie (see
     * {@link #interest_on_an_exact_half_paisa_tie_rounds_half_even_for_a_non_terminating_monthly_rate}).
     */
    @Test
    void one_hundred_percent_over_twelve_months() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("100000"), new BigDecimal("100"), 12,
                LocalDate.of(2026, 1, 1));
        assertThat(rows.get(0).payment()).isEqualTo(inr("13499.58"));
        assertThat(rows.get(0).interest()).isEqualTo(inr("8333.33"));
        assertThat(rows.get(0).principal()).isEqualTo(inr("5166.25"));
        assertThat(rows.get(1).interest()).isEqualTo(inr("7902.81"));
        assertThat(rows.get(1).principal()).isEqualTo(inr("5596.77"));
        assertThat(rows.get(1).closingBalance()).isEqualTo(inr("89236.98"));
        assertRowsAreConsistent(rows, inr("100000"));
    }

    /**
     * BUG (1 paisa): the monthly rate is stored truncated to 34 digits, so when the true interest is an exact
     * half-paisa tie it is always rounded <em>down</em> instead of HALF_EVEN (CLAUDE.md: HALF_EVEN for calculations).
     *
     * <p>10% p.a.: r = 10 / 1200 = 1/120 = 0.008333... (non-terminating). Balance 889.80:
     * 889.80 / 120 = 7.415 exactly, a tie; HALF_EVEN gives 7.42 (the kept digit 1 is odd). With r truncated,
     * 889.80 * 0.008333...3 = 7.41499...9, which rounds to 7.41.
     * Same at 100% p.a. on the 1,00,000 / 12-month schedule: row 3 opens at 89,236.98, 89,236.98 / 12 = 7,436.415
     * -> should be 7,436.42, is 7,436.41.
     */
    @Test
    void interest_on_an_exact_half_paisa_tie_rounds_half_even_for_a_non_terminating_monthly_rate() {
        assertThat(EmiCalculator.interestOn(inr("889.80"), EmiCalculator.monthlyRate(BigDecimal.TEN)))
                .isEqualTo(inr("7.42"));
        assertThat(EmiCalculator.interestOn(inr("89236.98"), EmiCalculator.monthlyRate(new BigDecimal("100"))))
                .isEqualTo(inr("7436.42"));
    }

    @Test
    void schedule_invariants_hold_for_many_terms() {
        for (String principal : List.of("0.01", "1", "999.99", "250000", "12345678.91")) {
            for (String rate : List.of("0", "0.0001", "6.5", "8.75", "15", "60")) {
                for (int months : List.of(1, 2, 3, 12, 59, 61, 120)) {
                    Money p = inr(principal);
                    List<ScheduledInstalment> rows = EmiCalculator.schedule(p, new BigDecimal(rate), months,
                            LocalDate.of(2026, 1, 31));
                    // the EMI is rounded up, so the balance may reach zero before the last month: at most n rows
                    assertThat(rows).as("%s %s %d", principal, rate, months).isNotEmpty().hasSizeLessThanOrEqualTo(months);
                    assertRowsAreConsistent(rows, p);
                    assertThat(rows).as("%s %s %d", principal, rate, months)
                            .allSatisfy(row -> assertThat(row.payment().isPositive()).isTrue());
                    assertThat(rows).extracting(ScheduledInstalment::number)
                            .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, rows.size()).boxed().toList());
                }
            }
        }
    }

    // ------------------------------------------------------------------ due dates

    @Test
    void due_dates_from_31_january_2026_clamp_to_28_february_and_return_to_31_march() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("6000"), new BigDecimal("12"), 6,
                LocalDate.of(2026, 1, 31));
        assertThat(rows).extracting(ScheduledInstalment::dueDate).containsExactly(
                LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 31),
                LocalDate.of(2026, 4, 30), LocalDate.of(2026, 5, 31), LocalDate.of(2026, 6, 30));
    }

    @Test
    void due_dates_from_31_january_2028_use_the_leap_day() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("3000"), new BigDecimal("12"), 3,
                LocalDate.of(2028, 1, 31));
        assertThat(rows).extracting(ScheduledInstalment::dueDate).containsExactly(
                LocalDate.of(2028, 1, 31), LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 31));
    }

    @Test
    void due_dates_from_a_leap_day_and_across_a_year_end() {
        // 29 Feb 2028 + 12 months = 28 Feb 2029 (no leap day); months in between keep the 29th
        List<ScheduledInstalment> leap = EmiCalculator.schedule(inr("13000"), new BigDecimal("12"), 13,
                LocalDate.of(2028, 2, 29));
        assertThat(leap.get(1).dueDate()).isEqualTo(LocalDate.of(2028, 3, 29));
        assertThat(leap.get(12).dueDate()).isEqualTo(LocalDate.of(2029, 2, 28));

        List<ScheduledInstalment> yearEnd = EmiCalculator.schedule(inr("3000"), new BigDecimal("12"), 3,
                LocalDate.of(2026, 12, 31));
        assertThat(yearEnd).extracting(ScheduledInstalment::dueDate).containsExactly(
                LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 28));
    }

    // ------------------------------------------------------------------ validation

    @Test
    void rejects_invalid_tenures_rates_and_principals() {
        assertThatThrownBy(() -> EmiCalculator.schedule(inr("1000"), BigDecimal.TEN, 0, LocalDate.of(2026, 1, 1)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), BigDecimal.TEN, -1))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), new BigDecimal("-0.0001"), 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.monthlyRate(new BigDecimal("-5")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("-0.01"), BigDecimal.TEN, 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("0.0001"), BigDecimal.TEN, 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(null, BigDecimal.TEN, 12)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), null, 12)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> EmiCalculator.schedule(inr("1000"), BigDecimal.TEN, 12, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void accepts_boundary_rates_and_trailing_zeros_beyond_four_places() {
        // 1000 * (1 + 1/12) = 1083.333... -> 1083.34 (rounded up)
        assertThat(EmiCalculator.emi(inr("1000"), new BigDecimal("100.0000"), 1)).isEqualTo(inr("1083.34"));
        // 9.000000 has six digits after the point but is 9 exactly
        assertThat(EmiCalculator.emi(inr("500000"), new BigDecimal("9.000000"), 60)).isEqualTo(inr("10379.18"));
        assertThat(EmiCalculator.emi(inr("1000"), BigDecimal.TEN, 600).isPositive()).isTrue();
    }

    // ------------------------------------------------------------------ former defects, fixed by rounding the EMI up

    /**
     * Was a bug when the EMI was rounded HALF_EVEN: at accepted but high rate x tenure combinations the EMI, rounded to
     * paise, was no more than the first month's interest, so the regular instalments paid no principal and the "last
     * instalment absorbs rounding" rule turned into a balloon of the whole principal.
     *
     * <p>1,00,000 at 36% (r = 0.03) for 480 months: (1.03)^480 is about 1.45 x 10^6, so
     * EMI = 3,000 * g / (g - 1) = 3,000.0021 -> 3,000.00 HALF_EVEN (interest in month 1 = 3,000.00, principal 0.00,
     * row 480 paid 1,03,000.00). Rounded up it is 3,000.01: row 1 repays 0.01 of principal, the balance keeps falling and
     * the schedule ends at row 429, paying 2,738.59 (opening 2,658.83 + interest 79.76; reference implementation).
     */
    @Test
    void every_regular_instalment_repays_some_principal_and_the_last_is_not_a_balloon() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("100000"), new BigDecimal("36"), 480,
                LocalDate.of(2026, 1, 5));
        Money emi = rows.get(0).payment();
        assertThat(emi).isEqualTo(inr("3000.01"));
        assertThat(rows.get(0).principal().isPositive())
                .as("instalment 1 must repay some principal (EMI %s, interest %s)", emi, rows.get(0).interest())
                .isTrue();
        // the schedule may end before row 480 (here at row 429); check whichever row is last
        ScheduledInstalment last = rows.get(rows.size() - 1);
        assertThat(last.payment().isLessThanOrEqualTo(emi.times(2)))
                .as("last instalment %s against an EMI of %s", last.payment(), emi)
                .isTrue();
    }

    /**
     * Was a bug: when the EMI rounds <em>up</em> at a high rate x tenure, the reducing balance reaches zero early and
     * the schedule still listed the remaining instalments, each with a payment of 0.00 (EmiMatcher then reported them
     * as DUE / MISSED). 1,00,00,000 at 100% for 240 months: EMI = 8,33,333.3333... + 0.0038 -> 8,33,333.34; with
     * single-rounding HALF_EVEN interest the balance reaches zero at instalment 233 (opening 5,11,933.60, interest
     * 42,661.13, payment 5,54,594.73; reference implementation) and the schedule now ends there.
     */
    @Test
    void no_instalment_is_scheduled_for_zero() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("10000000"), new BigDecimal("100"), 240,
                LocalDate.of(2026, 1, 5));
        assertThat(rows).allSatisfy(row ->
                assertThat(row.payment().isPositive()).as("payment of instalment %d", row.number()).isTrue());
    }
}
