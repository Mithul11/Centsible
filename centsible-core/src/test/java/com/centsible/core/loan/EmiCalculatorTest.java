package com.centsible.core.loan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.loan.PrepaymentSimulator.PrepaymentResult;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmiCalculatorTest {

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    private static Money sumPrincipal(List<ScheduledInstalment> rows) {
        return Money.sum(rows.stream().map(ScheduledInstalment::principal).toList(), Money.INR);
    }

    @Test
    void monthly_rate_is_annual_over_1200() {
        assertThat(EmiCalculator.monthlyRate(new BigDecimal("9"))).isEqualByComparingTo("0.0075");
        assertThat(EmiCalculator.monthlyRate(new BigDecimal("12.0"))).isEqualByComparingTo("0.01");
    }

    /**
     * Reference case P = 5,00,000, 9% p.a., 60 months.
     * r = 9 / 12 / 100 = 0.0075
     * (1 + r)^60 = 1.0075^60 = 1.565681026941564867866...
     * EMI = 500000 * 0.0075 * 1.5656810269415649 / (1.5656810269415649 - 1)
     *     = 3750 * 1.5656810269415649 / 0.5656810269415649
     *     = 5871.3038510308683 / 0.5656810269415649
     *     = 10379.177613177...  -> 10379.18 (HALF_EVEN to paise)
     * Instalment 1: interest = 500000 * 0.0075 = 3750.00, principal = 10379.18 - 3750.00 = 6629.18,
     *               closing = 493370.82
     * Instalment 2: interest = 493370.82 * 0.0075 = 3700.28115 -> 3700.28, principal = 6678.90,
     *               closing = 486691.92
     * Instalment 60 opens at 10301.71: interest = 77.262825 -> 77.26, principal = 10301.71 (absorbs rounding),
     *               payment = 10378.97
     * Total interest over the schedule = 122750.59 (checked with exact decimal arithmetic).
     */
    @Test
    void reference_emi_and_schedule_for_five_lakh_at_nine_percent_over_sixty_months() {
        Money principal = inr("500000");
        BigDecimal rate = new BigDecimal("9");

        assertThat(EmiCalculator.emi(principal, rate, 60)).isEqualTo(inr("10379.18"));

        List<ScheduledInstalment> rows = EmiCalculator.schedule(principal, rate, 60, LocalDate.of(2026, 11, 5));
        assertThat(rows).hasSize(60);
        ScheduledInstalment first = rows.get(0);
        assertThat(first.interest()).isEqualTo(inr("3750.00"));
        assertThat(first.principal()).isEqualTo(inr("6629.18"));
        assertThat(first.payment()).isEqualTo(inr("10379.18"));
        assertThat(first.closingBalance()).isEqualTo(inr("493370.82"));
        ScheduledInstalment second = rows.get(1);
        assertThat(second.interest()).isEqualTo(inr("3700.28"));
        assertThat(second.principal()).isEqualTo(inr("6678.90"));
        assertThat(second.closingBalance()).isEqualTo(inr("486691.92"));
        ScheduledInstalment last = rows.get(59);
        assertThat(last.openingBalance()).isEqualTo(inr("10301.71"));
        assertThat(last.interest()).isEqualTo(inr("77.26"));
        assertThat(last.principal()).isEqualTo(inr("10301.71"));
        assertThat(last.payment()).isEqualTo(inr("10378.97"));
        assertThat(last.closingBalance().isZero()).isTrue();
        assertThat(last.dueDate()).isEqualTo(LocalDate.of(2031, 10, 5));

        assertThat(sumPrincipal(rows)).isEqualTo(principal);
        assertThat(Money.sum(rows.stream().map(ScheduledInstalment::interest).toList(), Money.INR))
                .isEqualTo(inr("122750.59"));
        for (ScheduledInstalment row : rows) {
            assertThat(row.payment()).isEqualTo(row.principal().plus(row.interest()));
            assertThat(row.closingBalance()).isEqualTo(row.openingBalance().minus(row.principal()));
        }
    }

    /**
     * P = 3000, 12% p.a., 3 months. r = 0.01, 1.01^3 = 1.030301.
     * EMI = 3000 * 0.01 * 1.030301 / 0.030301 = 30.90903 / 0.030301 = 1020.0663... -> 1020.07
     * 1: interest 30.00,                principal 990.07,  closing 2009.93
     * 2: interest 20.0993 -> 20.10,     principal 999.97,  closing 1009.96
     * 3: interest 10.0996 -> 10.10,     principal 1009.96 (last absorbs), payment 1020.06
     * principal: 990.07 + 999.97 + 1009.96 = 3000.00
     */
    @Test
    void small_schedule_last_instalment_absorbs_rounding() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("3000"), new BigDecimal("12"), 3,
                LocalDate.of(2026, 1, 10));
        assertThat(rows).extracting(ScheduledInstalment::principal)
                .containsExactly(inr("990.07"), inr("999.97"), inr("1009.96"));
        assertThat(rows).extracting(ScheduledInstalment::interest)
                .containsExactly(inr("30.00"), inr("20.10"), inr("10.10"));
        assertThat(rows).extracting(ScheduledInstalment::payment)
                .containsExactly(inr("1020.07"), inr("1020.07"), inr("1020.06"));
        assertThat(sumPrincipal(rows)).isEqualTo(inr("3000.00"));
    }

    @Test
    void interest_is_rounded_once_straight_to_paise() {
        // 1000.33 * 0.0075 = 7.502475. Rounding to 4 places first gives 7.5025 and then 7.50 (HALF_EVEN tie);
        // rounding once gives 7.50 as well. 1000.67 * 0.0075 = 7.505025: once -> 7.51; via 7.5050 -> 7.50 (wrong).
        BigDecimal r = EmiCalculator.monthlyRate(new BigDecimal("9"));
        assertThat(EmiCalculator.interestOn(inr("1000.33"), r)).isEqualTo(inr("7.50"));
        assertThat(EmiCalculator.interestOn(inr("1000.67"), r)).isEqualTo(inr("7.51"));
    }

    @Test
    void zero_interest_loan_splits_principal_evenly_and_last_absorbs() {
        // 1000 / 3 = 333.333... -> 333.34 (EMI rounded up); last = 1000 - 666.68 = 333.32
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("1000"), BigDecimal.ZERO, 3,
                LocalDate.of(2026, 2, 1));
        assertThat(EmiCalculator.emi(inr("1000"), BigDecimal.ZERO, 3)).isEqualTo(inr("333.34"));
        assertThat(rows).extracting(ScheduledInstalment::principal)
                .containsExactly(inr("333.34"), inr("333.34"), inr("333.32"));
        assertThat(rows).allSatisfy(row -> assertThat(row.interest().isZero()).isTrue());
        assertThat(sumPrincipal(rows)).isEqualTo(inr("1000"));
    }

    @Test
    void zero_interest_twelve_months_of_one_lakh() {
        // 100000 / 12 = 8333.333... -> 8333.34 (rounded up); 11 * 8333.34 = 91666.74; last = 8333.26
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("100000"), new BigDecimal("0.00"), 12,
                LocalDate.of(2026, 1, 1));
        assertThat(rows.get(11).principal()).isEqualTo(inr("8333.26"));
        assertThat(sumPrincipal(rows)).isEqualTo(inr("100000"));
    }

    @Test
    void principal_sums_exactly_for_awkward_terms() {
        for (String rate : List.of("0", "0.01", "7.35", "10.5", "13.99", "24", "99.9999")) {
            for (int months : List.of(1, 2, 7, 13, 36, 84, 240, 360)) {
                Money principal = inr("123457.89");
                List<ScheduledInstalment> rows = EmiCalculator.schedule(principal, new BigDecimal(rate), months,
                        LocalDate.of(2026, 1, 31));
                assertThat(sumPrincipal(rows)).as("rate %s months %d", rate, months).isEqualTo(principal);
                assertThat(rows).allSatisfy(row -> {
                    assertThat(row.principal().isNegative()).isFalse();
                    assertThat(row.closingBalance().isNegative()).isFalse();
                });
            }
        }
    }

    @Test
    void one_month_loan_pays_principal_plus_one_month_interest() {
        // 10000 * 0.01 = 100.00 interest; EMI = 10000 * 0.01 * 1.01 / 0.01 = 10100.00
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("10000"), new BigDecimal("12"), 1,
                LocalDate.of(2026, 3, 1));
        assertThat(rows.get(0).payment()).isEqualTo(inr("10100.00"));
        assertThat(rows.get(0).principal()).isEqualTo(inr("10000"));
    }

    @Test
    void due_dates_keep_the_original_day_of_month_after_short_months() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("4000"), new BigDecimal("12"), 4,
                LocalDate.of(2028, 1, 31));
        assertThat(rows).extracting(ScheduledInstalment::dueDate).containsExactly(LocalDate.of(2028, 1, 31),
                LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 31), LocalDate.of(2028, 4, 30));
        List<ScheduledInstalment> nonLeap = EmiCalculator.schedule(inr("4000"), new BigDecimal("12"), 2,
                LocalDate.of(2026, 1, 30));
        assertThat(nonLeap.get(1).dueDate()).isEqualTo(LocalDate.of(2026, 2, 28));
    }

    @Test
    void scale_of_inputs_does_not_change_the_result() {
        assertThat(EmiCalculator.emi(inr("500000.0"), new BigDecimal("9.00"), 60))
                .isEqualTo(EmiCalculator.emi(inr("500000.0000"), new BigDecimal("9"), 60));
    }

    @Test
    void rejects_invalid_terms() {
        assertThatThrownBy(() -> EmiCalculator.emi(inr("0"), BigDecimal.TEN, 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("-5"), BigDecimal.TEN, 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("100.005"), BigDecimal.TEN, 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), new BigDecimal("-1"), 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), new BigDecimal("100.01"), 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), new BigDecimal("9.00001"), 12))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), BigDecimal.TEN, 0))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(inr("1000"), BigDecimal.TEN, 601))
                .isInstanceOf(DomainValidationException.class);
    }

    // ------------------------------------------------------------------ prepayment

    /**
     * Schedule of the 3000 / 12% / 3-month loan above. Prepay 1000 right after instalment 1:
     * outstanding = 2009.93, baseline = instalments 2 and 3: interest 20.10 + 10.10 = 30.20 over 2 months.
     * New balance = 2009.93 - 1000 = 1009.93; interest = 10.0993 -> 10.10; 1009.93 + 10.10 = 1020.03 <= EMI 1020.07,
     * so it is the last instalment. New interest = 10.10, interest saved = 30.20 - 10.10 = 20.10, months saved = 1.
     */
    @Test
    void prepayment_saves_interest_and_months_keeping_the_emi() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("3000"), new BigDecimal("12"), 3,
                LocalDate.of(2026, 1, 10));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, new BigDecimal("12"), 1, inr("1000"));

        assertThat(result.outstandingBefore()).isEqualTo(inr("2009.93"));
        assertThat(result.baselineInterest()).isEqualTo(inr("30.20"));
        assertThat(result.baselineMonths()).isEqualTo(2);
        assertThat(result.newMonths()).isEqualTo(1);
        assertThat(result.newInterest()).isEqualTo(inr("10.10"));
        assertThat(result.interestSaved()).isEqualTo(inr("20.10"));
        assertThat(result.monthsSaved()).isEqualTo(1);
    }

    @Test
    void prepayment_on_the_reference_loan_after_one_year() {
        // Values checked with exact decimal arithmetic using the same rounding rules.
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("500000"), new BigDecimal("9"), 60,
                LocalDate.of(2026, 1, 5));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, new BigDecimal("9"), 12, inr("100000"));

        assertThat(result.outstandingBefore()).isEqualTo(inr("417084.97"));
        assertThat(result.baselineInterest()).isEqualTo(inr("81115.46"));
        assertThat(result.newMonths()).isEqualTo(35);
        assertThat(result.newInterest()).isEqualTo(inr("44399.23"));
        assertThat(result.interestSaved()).isEqualTo(inr("36716.23"));
        assertThat(result.monthsSaved()).isEqualTo(13);
    }

    @Test
    void prepayment_of_the_whole_balance_closes_the_loan() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("3000"), new BigDecimal("12"), 3,
                LocalDate.of(2026, 1, 10));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, new BigDecimal("12"), 1, inr("5000"));
        assertThat(result.appliedPrepayment()).isEqualTo(inr("2009.93"));
        assertThat(result.newMonths()).isZero();
        assertThat(result.interestSaved()).isEqualTo(inr("30.20"));
        assertThat(result.monthsSaved()).isEqualTo(2);
    }

    @Test
    void zero_interest_prepayment_saves_months_but_no_interest() {
        // 100000 - 25000 = 75000 left at EMI 8333.34 (rounded up): 8 instalments pay 66666.72, a 9th pays the
        // remaining 8333.28 (no more than the EMI). 12 - 9 = 3 months saved.
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("100000"), BigDecimal.ZERO, 12,
                LocalDate.of(2026, 1, 1));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, BigDecimal.ZERO, 0, inr("25000"));
        assertThat(result.newMonths()).isEqualTo(9);
        assertThat(result.monthsSaved()).isEqualTo(3);
        assertThat(result.interestSaved().isZero()).isTrue();
    }

    @Test
    void tiny_prepayment_never_lengthens_the_loan() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("500000"), new BigDecimal("9"), 60,
                LocalDate.of(2026, 1, 5));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, new BigDecimal("9"), 30, inr("0.01"));
        assertThat(result.monthsSaved()).isGreaterThanOrEqualTo(0);
        assertThat(result.interestSaved().isNegative()).isFalse();
    }

    @Test
    void prepayment_rejects_bad_input() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("3000"), new BigDecimal("12"), 3,
                LocalDate.of(2026, 1, 10));
        BigDecimal rate = new BigDecimal("12");
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(rows, rate, 1, inr("0")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(rows, rate, 3, inr("10")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(rows, rate, -1, inr("10")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(rows, rate, 0, inr("10.001")))
                .isInstanceOf(DomainValidationException.class);
    }
}
