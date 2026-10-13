package com.centsible.core.loan;

import com.centsible.core.loan.EmiMatcher.Debit;
import com.centsible.core.loan.EmiMatcher.InstalmentStatus;
import com.centsible.core.loan.EmiMatcher.Status;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Boundary cases of {@link EmiMatcher}: tolerance, the +/-5 day window, tie-breaks and the grace period. */
class EmiMatcherEdgeCaseTest {

    private static final Money EMI = Money.inr("10379.18");

    private static ScheduledInstalment instalment(int number, LocalDate due) {
        return instalment(number, due, EMI);
    }

    private static ScheduledInstalment instalment(int number, LocalDate due, Money payment) {
        return new ScheduledInstalment(number, due, Money.inr("100000"), payment, payment, Money.zeroInr(),
                Money.inr("100000").minus(payment));
    }

    private static Debit debit(int id, LocalDate date, String amount) {
        return new Debit(new UUID(0, id), date, Money.inr(amount));
    }

    private static List<InstalmentStatus> match(ScheduledInstalment instalment, List<Debit> debits, LocalDate today) {
        return EmiMatcher.match(List.of(instalment), debits, today);
    }

    // ------------------------------------------------------------------ amount tolerance

    @Test
    void at_exactly_one_hundred_rupees_the_one_percent_and_the_one_rupee_floor_coincide() {
        // 1% of 100.00 = 1.0000 = the floor: tolerance 1.00 either side, inclusive
        Money emi = Money.inr("100.00");
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("101.00"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("101.0001"))).isFalse();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("99.00"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("98.9999"))).isFalse();
    }

    @Test
    void just_above_one_hundred_rupees_the_percentage_takes_over() {
        // 1% of 100.01 = 1.0001 > 1.00: 100.01 + 1.0001 = 101.0101, 100.01 - 1.0001 = 99.0099
        Money emi = Money.inr("100.01");
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("101.0101"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("101.0102"))).isFalse();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("99.0099"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("99.0098"))).isFalse();
    }

    @Test
    void just_below_one_hundred_rupees_the_floor_applies() {
        // 1% of 99.99 = 0.9999 < 1.00: tolerance 1.00
        Money emi = Money.inr("99.99");
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("100.99"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("100.9901"))).isFalse();
    }

    @Test
    void exactly_one_percent_of_a_round_emi() {
        // 1% of 10,000 = 100.00
        Money emi = Money.inr("10000");
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("10100"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("10100.0001"))).isFalse();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("9900"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(emi, Money.inr("9899.9999"))).isFalse();
    }

    @Test
    void a_debit_in_another_currency_never_matches() {
        Money usd = Money.of("10379.18", Currency.getInstance("USD"));
        assertThat(EmiMatcher.withinTolerance(EMI, usd)).isFalse();
    }

    @Test
    void a_debit_in_the_window_but_outside_the_tolerance_does_not_pay() {
        // 1% of 10,379.18 = 103.7918; 10,379.18 - 103.80 = 10,275.38 is 0.0082 too low
        List<InstalmentStatus> statuses = match(instalment(1, LocalDate.of(2026, 10, 5)),
                List.of(debit(1, LocalDate.of(2026, 10, 5), "10275.38")), LocalDate.of(2026, 10, 11));
        assertThat(statuses.get(0).status()).isEqualTo(Status.MISSED);
        assertThat(statuses.get(0).matchedDebit()).isNull();
    }

    // ------------------------------------------------------------------ date window across month ends

    @Test
    void window_after_a_31st_due_date_runs_into_the_next_month() {
        ScheduledInstalment due31Mar = instalment(1, LocalDate.of(2026, 3, 31));
        LocalDate today = LocalDate.of(2026, 4, 30);
        assertThat(match(due31Mar, List.of(debit(1, LocalDate.of(2026, 4, 5), "10379.18")), today).get(0).status())
                .isEqualTo(Status.PAID);
        assertThat(match(due31Mar, List.of(debit(1, LocalDate.of(2026, 4, 6), "10379.18")), today).get(0).status())
                .isEqualTo(Status.MISSED);
    }

    @Test
    void window_before_1_march_2028_counts_the_leap_day() {
        // 1 Mar 2028 - 5 days = 25 Feb 2028 (29, 28, 27, 26, 25)
        ScheduledInstalment due1Mar = instalment(1, LocalDate.of(2028, 3, 1));
        LocalDate today = LocalDate.of(2028, 3, 20);
        assertThat(match(due1Mar, List.of(debit(1, LocalDate.of(2028, 2, 25), "10379.18")), today).get(0).status())
                .isEqualTo(Status.PAID);
        assertThat(match(due1Mar, List.of(debit(1, LocalDate.of(2028, 2, 24), "10379.18")), today).get(0).status())
                .isEqualTo(Status.MISSED);
    }

    // ------------------------------------------------------------------ several candidates

    @Test
    void of_two_debits_near_one_due_date_the_closer_date_wins_and_the_other_stays_unused() {
        List<InstalmentStatus> statuses = match(instalment(1, LocalDate.of(2026, 10, 10)), List.of(
                debit(1, LocalDate.of(2026, 10, 8), "10379.18"),     // 2 days early
                debit(2, LocalDate.of(2026, 10, 11), "10379.18")),   // 1 day late
                LocalDate.of(2026, 10, 20));
        assertThat(statuses.get(0).matchedDebit().transactionId()).isEqualTo(new UUID(0, 2));
    }

    @Test
    void at_equal_distance_the_closer_amount_wins() {
        List<InstalmentStatus> statuses = match(instalment(1, LocalDate.of(2026, 10, 10)), List.of(
                debit(1, LocalDate.of(2026, 10, 8), "10379.00"),     // 2 days, 0.18 off
                debit(2, LocalDate.of(2026, 10, 12), "10379.18")),   // 2 days, exact
                LocalDate.of(2026, 10, 20));
        assertThat(statuses.get(0).matchedDebit().transactionId()).isEqualTo(new UUID(0, 2));
    }

    @Test
    void at_equal_distance_and_amount_the_earlier_date_wins_then_the_lowest_id() {
        List<InstalmentStatus> byDate = match(instalment(1, LocalDate.of(2026, 10, 10)), List.of(
                debit(1, LocalDate.of(2026, 10, 12), "10379.18"),
                debit(2, LocalDate.of(2026, 10, 8), "10379.18")),
                LocalDate.of(2026, 10, 20));
        assertThat(byDate.get(0).matchedDebit().transactionId()).isEqualTo(new UUID(0, 2));

        List<InstalmentStatus> byId = match(instalment(1, LocalDate.of(2026, 10, 10)), List.of(
                debit(9, LocalDate.of(2026, 10, 10), "10379.18"),
                debit(3, LocalDate.of(2026, 10, 10), "10379.18")),
                LocalDate.of(2026, 10, 20));
        assertThat(byId.get(0).matchedDebit().transactionId()).isEqualTo(new UUID(0, 3));
    }

    @Test
    void one_debit_near_two_due_dates_goes_to_the_earlier_instalment_as_implemented() {
        // Instalments are matched in order, so instalment 1 (due 1 Jan) claims the 4 Jan debit even though it is
        // closer to instalment 2 (due 5 Jan). Instalment 2 is still within its grace period on 7 Jan.
        List<InstalmentStatus> statuses = EmiMatcher.match(List.of(
                        instalment(1, LocalDate.of(2026, 1, 1)),
                        instalment(2, LocalDate.of(2026, 1, 5))),
                List.of(debit(1, LocalDate.of(2026, 1, 4), "10379.18")), LocalDate.of(2026, 1, 7));
        assertThat(statuses).extracting(InstalmentStatus::status).containsExactly(Status.PAID, Status.DUE);
        assertThat(statuses.get(0).matchedDebit().transactionId()).isEqualTo(new UUID(0, 1));
        assertThat(statuses.get(1).matchedDebit()).isNull();
    }

    @Test
    void a_debit_is_not_reused_for_a_later_instalment_with_a_different_amount() {
        // last instalment of a schedule often differs by a few paise; a single debit still pays only one
        List<InstalmentStatus> statuses = EmiMatcher.match(List.of(
                        instalment(1, LocalDate.of(2026, 9, 30)),
                        instalment(2, LocalDate.of(2026, 10, 3), Money.inr("10378.97"))),
                List.of(debit(1, LocalDate.of(2026, 10, 1), "10379.18")), LocalDate.of(2026, 10, 9));
        assertThat(statuses).extracting(InstalmentStatus::status).containsExactly(Status.PAID, Status.MISSED);
    }

    // ------------------------------------------------------------------ grace period

    @Test
    void missed_exactly_after_the_grace_period_across_a_month_end() {
        // due 31 Jan 2026; grace ends 5 Feb (inclusive)
        ScheduledInstalment due = instalment(1, LocalDate.of(2026, 1, 31));
        assertThat(match(due, List.of(), LocalDate.of(2026, 1, 30)).get(0).status()).isEqualTo(Status.UPCOMING);
        assertThat(match(due, List.of(), LocalDate.of(2026, 1, 31)).get(0).status()).isEqualTo(Status.DUE);
        assertThat(match(due, List.of(), LocalDate.of(2026, 2, 5)).get(0).status()).isEqualTo(Status.DUE);
        assertThat(match(due, List.of(), LocalDate.of(2026, 2, 6)).get(0).status()).isEqualTo(Status.MISSED);
    }

    @Test
    void a_late_debit_on_the_last_grace_day_still_pays() {
        List<InstalmentStatus> statuses = match(instalment(1, LocalDate.of(2026, 1, 31)),
                List.of(debit(1, LocalDate.of(2026, 2, 5), "10379.18")), LocalDate.of(2026, 2, 5));
        assertThat(statuses.get(0).status()).isEqualTo(Status.PAID);
    }

    @Test
    void no_instalments_gives_no_statuses() {
        assertThat(EmiMatcher.match(List.of(), List.of(debit(1, LocalDate.of(2026, 1, 1), "1")),
                LocalDate.of(2026, 1, 1))).isEmpty();
    }
}
