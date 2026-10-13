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

/**
 * Prepayment edge cases. Most use the 3,000 / 12% / 3-month loan worked in {@link EmiCalculatorTest}:
 * <pre>
 *   EMI 1,020.07, r = 0.01
 *   1: opening 3,000.00   interest 30.00  principal   990.07  closing 2,009.93
 *   2: opening 2,009.93   interest 20.10  principal   999.97  closing 1,009.96
 *   3: opening 1,009.96   interest 10.10  principal 1,009.96  payment 1,020.06
 * </pre>
 */
class PrepaymentSimulatorEdgeCaseTest {

    private static final BigDecimal TWELVE = new BigDecimal("12");

    private static Money inr(String amount) {
        return Money.inr(amount);
    }

    private static List<ScheduledInstalment> threeMonthLoan() {
        return EmiCalculator.schedule(inr("3000"), TWELVE, 3, LocalDate.of(2026, 1, 10));
    }

    /**
     * Prepay 1,000 before the first instalment. Baseline: 30.00 + 20.10 + 10.10 = 60.20 interest over 3 months.
     * New balance 2,000.00:
     *   month 1: interest 20.00; 2,020.00 > EMI 1,020.07, so principal = 1,020.07 - 20.00 = 1,000.07; balance 999.93
     *   month 2: interest 999.93 * 0.01 = 9.9993 -> 10.00; 999.93 + 10.00 = 1,009.93 <= 1,020.07: last instalment
     * newInterest = 30.00, interestSaved = 60.20 - 30.00 = 30.20, monthsSaved = 3 - 2 = 1.
     */
    @Test
    void prepayment_before_the_first_instalment() {
        PrepaymentResult result = PrepaymentSimulator.simulate(threeMonthLoan(), TWELVE, 0, inr("1000"));

        assertThat(result.outstandingBefore()).isEqualTo(inr("3000"));
        assertThat(result.appliedPrepayment()).isEqualTo(inr("1000"));
        assertThat(result.emi()).isEqualTo(inr("1020.07"));
        assertThat(result.baselineMonths()).isEqualTo(3);
        assertThat(result.baselineInterest()).isEqualTo(inr("60.20"));
        assertThat(result.newMonths()).isEqualTo(2);
        assertThat(result.newInterest()).isEqualTo(inr("30.00"));
        assertThat(result.interestSaved()).isEqualTo(inr("30.20"));
        assertThat(result.monthsSaved()).isEqualTo(1);
    }

    /**
     * Prepay 500 right before the last instalment: outstanding 1,009.96, baseline 10.10 over 1 month.
     * New balance 509.96, interest 5.0996 -> 5.10. The loan cannot get shorter than one month.
     * interestSaved = 10.10 - 5.10 = 5.00, monthsSaved = 0.
     */
    @Test
    void prepayment_in_the_last_month_saves_interest_but_no_months() {
        PrepaymentResult result = PrepaymentSimulator.simulate(threeMonthLoan(), TWELVE, 2, inr("500"));

        assertThat(result.outstandingBefore()).isEqualTo(inr("1009.96"));
        assertThat(result.baselineMonths()).isEqualTo(1);
        assertThat(result.baselineInterest()).isEqualTo(inr("10.10"));
        assertThat(result.newMonths()).isEqualTo(1);
        assertThat(result.newInterest()).isEqualTo(inr("5.10"));
        assertThat(result.interestSaved()).isEqualTo(inr("5.00"));
        assertThat(result.monthsSaved()).isZero();
    }

    @Test
    void prepaying_all_but_one_paisa_in_the_last_month() {
        // balance 0.01, interest 0.0001 -> 0.00: one more month, no interest
        PrepaymentResult result = PrepaymentSimulator.simulate(threeMonthLoan(), TWELVE, 2, inr("1009.95"));
        assertThat(result.newMonths()).isEqualTo(1);
        assertThat(result.newInterest().isZero()).isTrue();
        assertThat(result.interestSaved()).isEqualTo(inr("10.10"));
        assertThat(result.monthsSaved()).isZero();
    }

    @Test
    void prepaying_exactly_the_outstanding_balance_closes_the_loan() {
        PrepaymentResult result = PrepaymentSimulator.simulate(threeMonthLoan(), TWELVE, 2, inr("1009.96"));
        assertThat(result.appliedPrepayment()).isEqualTo(inr("1009.96"));
        assertThat(result.newMonths()).isZero();
        assertThat(result.newInterest().isZero()).isTrue();
        assertThat(result.interestSaved()).isEqualTo(inr("10.10"));
        assertThat(result.monthsSaved()).isEqualTo(1);
    }

    @Test
    void prepaying_more_than_the_whole_loan_up_front_is_capped_and_saves_all_interest() {
        PrepaymentResult result = PrepaymentSimulator.simulate(threeMonthLoan(), TWELVE, 0, inr("999999"));
        assertThat(result.appliedPrepayment()).isEqualTo(inr("3000"));
        assertThat(result.newMonths()).isZero();
        assertThat(result.interestSaved()).isEqualTo(inr("60.20"));
        assertThat(result.monthsSaved()).isEqualTo(3);
    }

    /**
     * One-instalment loan: 10,000 at 12% for 1 month, payment 10,100.00 (interest 100.00).
     * Prepay 4,000: balance 6,000, interest 60.00, still one month. interestSaved = 40.00.
     */
    @Test
    void one_instalment_loan() {
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("10000"), TWELVE, 1, LocalDate.of(2026, 5, 1));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, TWELVE, 0, inr("4000"));
        assertThat(result.emi()).isEqualTo(inr("10100.00"));
        assertThat(result.baselineInterest()).isEqualTo(inr("100.00"));
        assertThat(result.newMonths()).isEqualTo(1);
        assertThat(result.newInterest()).isEqualTo(inr("60.00"));
        assertThat(result.interestSaved()).isEqualTo(inr("40.00"));
        assertThat(result.monthsSaved()).isZero();
    }

    /**
     * 10,000 at 60% (r = 0.05) for 2 months: EMI 5,378.05, interest 500.00 + 256.10 = 756.10.
     * Prepay 5,000 up front: balance 5,000, interest 250.00, 5,250.00 <= 5,378.05 so it is the last month.
     * interestSaved = 756.10 - 250.00 = 506.10, monthsSaved = 1.
     */
    @Test
    void high_rate_prepayment() {
        BigDecimal sixty = new BigDecimal("60");
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("10000"), sixty, 2, LocalDate.of(2026, 1, 15));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, sixty, 0, inr("5000"));
        assertThat(result.newMonths()).isEqualTo(1);
        assertThat(result.newInterest()).isEqualTo(inr("250.00"));
        assertThat(result.interestSaved()).isEqualTo(inr("506.10"));
        assertThat(result.monthsSaved()).isEqualTo(1);
    }

    @Test
    void zero_rate_one_paisa_prepayment_keeps_the_original_length() {
        // 1,000 / 3 at 0%: EMI 333.33. 999.99 left: 333.33, 333.33, then the forced last month pays 333.33.
        List<ScheduledInstalment> rows = EmiCalculator.schedule(inr("1000"), BigDecimal.ZERO, 3, LocalDate.of(2026, 1, 1));
        PrepaymentResult result = PrepaymentSimulator.simulate(rows, BigDecimal.ZERO, 0, inr("0.01"));
        assertThat(result.newMonths()).isEqualTo(3);
        assertThat(result.monthsSaved()).isZero();
        assertThat(result.interestSaved().isZero()).isTrue();
    }

    @Test
    void rejects_zero_negative_and_empty_input() {
        List<ScheduledInstalment> rows = threeMonthLoan();
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(rows, TWELVE, 0, inr("0.0000")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(rows, TWELVE, 0, inr("-100")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(List.of(), TWELVE, 0, inr("100")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> PrepaymentSimulator.simulate(rows, TWELVE, 0, null))
                .isInstanceOf(NullPointerException.class);
    }
}
