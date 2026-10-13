package com.centsible.core.loan;

import com.centsible.core.loan.EmiMatcher.Debit;
import com.centsible.core.loan.EmiMatcher.InstalmentStatus;
import com.centsible.core.loan.EmiMatcher.Status;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EmiMatcherTest {

    private static final Money EMI = Money.inr("10379.18");

    private static ScheduledInstalment instalment(int number, LocalDate due) {
        return new ScheduledInstalment(number, due, Money.inr("100000"), EMI, Money.inr("9000"), Money.inr("1379.18"),
                Money.inr("91000"));
    }

    private static Debit debit(String id, LocalDate date, String amount) {
        return new Debit(UUID.fromString("00000000-0000-0000-0000-00000000000" + id), date, Money.inr(amount));
    }

    @Test
    void tolerance_is_the_larger_of_one_rupee_and_one_percent() {
        // 1% of 10379.18 = 103.7918; so 10379.18 +/- 103.7918 matches
        assertThat(EmiMatcher.withinTolerance(EMI, Money.inr("10482.9718"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(EMI, Money.inr("10482.9719"))).isFalse();
        assertThat(EmiMatcher.withinTolerance(EMI, Money.inr("10275.3882"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(EMI, Money.inr("10275.3881"))).isFalse();
        // 1% of 50.00 = 0.50 < 1.00, so the 1.00 floor applies
        assertThat(EmiMatcher.withinTolerance(Money.inr("50"), Money.inr("51.00"))).isTrue();
        assertThat(EmiMatcher.withinTolerance(Money.inr("50"), Money.inr("51.0001"))).isFalse();
        // scale does not matter
        assertThat(EmiMatcher.withinTolerance(Money.inr("50.0"), Money.inr("50.00"))).isTrue();
    }

    @Test
    void date_window_is_five_days_either_side_inclusive() {
        LocalDate due = LocalDate.of(2026, 3, 1);
        assertThat(EmiMatcher.withinWindow(due, LocalDate.of(2026, 2, 24))).isTrue(); // 28-day Feb: 1 Mar - 5
        assertThat(EmiMatcher.withinWindow(due, LocalDate.of(2026, 2, 23))).isFalse();
        assertThat(EmiMatcher.withinWindow(due, LocalDate.of(2026, 3, 6))).isTrue();
        assertThat(EmiMatcher.withinWindow(due, LocalDate.of(2026, 3, 7))).isFalse();
    }

    @Test
    void matches_paid_instalments_and_flags_missed_after_grace() {
        List<ScheduledInstalment> schedule = List.of(
                instalment(1, LocalDate.of(2026, 7, 5)),
                instalment(2, LocalDate.of(2026, 8, 5)),
                instalment(3, LocalDate.of(2026, 9, 5)),
                instalment(4, LocalDate.of(2026, 10, 5)),
                instalment(5, LocalDate.of(2026, 11, 5)));
        List<Debit> debits = List.of(
                debit("1", LocalDate.of(2026, 7, 6), "10379.00"),   // bank rounded, a day late
                debit("2", LocalDate.of(2026, 8, 3), "10379.18"),   // two days early
                debit("3", LocalDate.of(2026, 9, 25), "10379.18")); // outside the window for 5 Sep
        LocalDate today = LocalDate.of(2026, 10, 9);

        List<InstalmentStatus> statuses = EmiMatcher.match(schedule, debits, today);

        assertThat(statuses).extracting(InstalmentStatus::status)
                .containsExactly(Status.PAID, Status.PAID, Status.MISSED, Status.DUE, Status.UPCOMING);
        assertThat(statuses.get(0).matchedDebit().transactionId()).isEqualTo(debits.get(0).transactionId());
        assertThat(statuses.get(2).matchedDebit()).isNull();
    }

    @Test
    void grace_ends_exactly_five_days_after_due() {
        LocalDate due = LocalDate.of(2026, 2, 28);
        assertThat(EmiMatcher.statusWithoutDebit(due, LocalDate.of(2026, 2, 27))).isEqualTo(Status.UPCOMING);
        assertThat(EmiMatcher.statusWithoutDebit(due, due)).isEqualTo(Status.DUE);
        assertThat(EmiMatcher.statusWithoutDebit(due, LocalDate.of(2026, 3, 5))).isEqualTo(Status.DUE);
        assertThat(EmiMatcher.statusWithoutDebit(due, LocalDate.of(2026, 3, 6))).isEqualTo(Status.MISSED);
    }

    @Test
    void one_debit_pays_only_one_instalment_and_the_closest_date_wins() {
        // Two instalments 4 days apart would both accept the debit on 3 Jan; instalment 1 takes it first.
        List<ScheduledInstalment> schedule = List.of(
                instalment(1, LocalDate.of(2026, 1, 1)),
                instalment(2, LocalDate.of(2026, 1, 5)));
        List<Debit> debits = List.of(
                debit("1", LocalDate.of(2026, 1, 3), "10379.18"),
                debit("2", LocalDate.of(2026, 1, 2), "10379.18"));
        List<InstalmentStatus> statuses = EmiMatcher.match(schedule, debits, LocalDate.of(2026, 1, 20));
        assertThat(statuses.get(0).matchedDebit().transactionId()).isEqualTo(debits.get(1).transactionId());
        assertThat(statuses.get(1).matchedDebit().transactionId()).isEqualTo(debits.get(0).transactionId());
    }

    @Test
    void an_early_debit_marks_an_upcoming_instalment_paid() {
        List<ScheduledInstalment> schedule = List.of(instalment(1, LocalDate.of(2026, 11, 1)));
        List<InstalmentStatus> statuses = EmiMatcher.match(schedule,
                List.of(debit("1", LocalDate.of(2026, 10, 28), "10379.18")), LocalDate.of(2026, 10, 28));
        assertThat(statuses.get(0).status()).isEqualTo(Status.PAID);
    }
}
