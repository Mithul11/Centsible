package com.centsible.core.loan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.loan.EmiMatcher.Debit;
import com.centsible.core.loan.EmiMatcher.InstalmentStatus;
import com.centsible.core.loan.EmiMatcher.LoanDebits;
import com.centsible.core.loan.EmiMatcher.Status;
import com.centsible.core.loan.LoanService.CreateLoan;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Cross-loan debit matching (one debit pays at most one EMI of any loan), the bounded safe-to-spend window, and the
 * create-time limits on loans (count, first due date, positive EMI).
 */
class LoanMatchingAndLimitsTest {

    private static final UUID USER = new UUID(1, 1);
    // 2026-10-12T20:00Z is 13 Oct 2026 01:30 in India
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T20:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 13);

    private final LoanRepository loans = mock(LoanRepository.class);
    private final LoanInstalmentRepository instalments = mock(LoanInstalmentRepository.class);
    private final LedgerReader ledger = mock(LedgerReader.class);
    private final IdempotentExecutor idempotent = mock(IdempotentExecutor.class);
    private final LoanService service = new LoanService(loans, instalments, ledger, idempotent, CLOCK);

    private final List<Loan> userLoans = new ArrayList<>();
    private final List<TransactionView> expenses = new ArrayList<>();

    @BeforeEach
    void wireMocks() {
        when(loans.findByUserIdOrderByCreatedAtAscIdAsc(USER)).thenReturn(userLoans);
        when(ledger.liveExpenses(eq(USER), any(), any())).thenReturn(expenses);
    }

    private Loan loan(int n, String principal, String rate, int tenure, LocalDate firstDue) {
        UUID id = new UUID(2, n);
        BigDecimal r = new BigDecimal(rate);
        Money p = Money.inr(principal);
        List<ScheduledInstalment> rows = EmiCalculator.schedule(p, r, tenure, firstDue);
        Loan loan = new Loan(id, USER, "Loan " + n, p, r, tenure, firstDue, EmiCalculator.emi(p, r, tenure), null,
                "key-" + n, Instant.EPOCH);
        when(loans.findByIdAndUserId(id, USER)).thenReturn(Optional.of(loan));
        when(instalments.findByUserIdAndLoanIdOrderByInstalmentNoAsc(USER, id))
                .thenReturn(rows.stream().map(row -> new LoanInstalment(id, USER, row)).toList());
        userLoans.add(loan);
        return loan;
    }

    private void expense(int n, LocalDate date, String amount) {
        expenses.add(new TransactionView(new UUID(3, n), TransactionKind.EXPENSE, new UUID(4, 1), null,
                Money.inr(amount), date, "NACH EMI", "EMI", List.of(), List.of(), null, null, Instant.EPOCH,
                Instant.EPOCH, 0));
    }

    private static ScheduledInstalment row(int number, LocalDate due, String payment) {
        Money pay = Money.inr(payment);
        return new ScheduledInstalment(number, due, pay, pay, pay, Money.inr("0"), Money.inr("0"));
    }

    // ------------------------------------------------------------------ EmiMatcher.matchAll

    @Test
    void one_debit_pays_only_one_of_two_loans_with_the_same_emi_and_due_date() {
        UUID first = new UUID(9, 1);
        UUID second = new UUID(9, 2);
        LocalDate due = LocalDate.of(2026, 10, 10);
        Debit debit = new Debit(new UUID(3, 1), due, Money.inr("1000.00"));

        Map<UUID, List<InstalmentStatus>> result = EmiMatcher.matchAll(List.of(
                new LoanDebits(second, List.of(row(1, due, "1000.00")), List.of(debit)),
                new LoanDebits(first, List.of(row(1, due, "1000.00")), List.of(debit))), TODAY);

        // same due date: the lower loan ID goes first and takes the debit
        assertThat(result.get(first)).singleElement().extracting(InstalmentStatus::status).isEqualTo(Status.PAID);
        assertThat(result.get(second)).singleElement().extracting(InstalmentStatus::status).isEqualTo(Status.DUE);
    }

    @Test
    void the_instalment_due_earlier_takes_a_shared_debit_whatever_the_loan_id() {
        UUID lowId = new UUID(9, 1);
        UUID highId = new UUID(9, 2);
        Debit debit = new Debit(new UUID(3, 1), LocalDate.of(2026, 10, 9), Money.inr("500.00"));

        Map<UUID, List<InstalmentStatus>> result = EmiMatcher.matchAll(List.of(
                new LoanDebits(lowId, List.of(row(1, LocalDate.of(2026, 10, 12), "500.00")), List.of(debit)),
                new LoanDebits(highId, List.of(row(1, LocalDate.of(2026, 10, 8), "500.00")), List.of(debit))),
                TODAY);

        assertThat(result.get(highId).get(0).status()).isEqualTo(Status.PAID);
        assertThat(result.get(lowId).get(0).status()).isEqualTo(Status.DUE);
    }

    @Test
    void debits_outside_the_window_are_skipped_and_order_of_input_does_not_matter() {
        UUID id = new UUID(9, 1);
        LocalDate due = LocalDate.of(2026, 10, 10);
        List<Debit> debits = List.of(
                new Debit(new UUID(3, 4), LocalDate.of(2026, 10, 16), Money.inr("700.00")), // due + 6: outside
                new Debit(new UUID(3, 3), LocalDate.of(2026, 10, 12), Money.inr("700.00")),
                new Debit(new UUID(3, 2), LocalDate.of(2026, 10, 4), Money.inr("700.00")), // due - 6: outside
                new Debit(new UUID(3, 1), LocalDate.of(2026, 10, 9), Money.inr("700.00")));
        List<InstalmentStatus> result = EmiMatcher.matchAll(
                List.of(new LoanDebits(id, List.of(row(1, due, "700.00")), debits)), TODAY).get(id);
        // 9 Oct and 12 Oct are both in the window; 9 Oct is closer to the due date
        assertThat(result.get(0).matchedDebit().transactionId()).isEqualTo(new UUID(3, 1));
    }

    // ------------------------------------------------------------------ LoanService across loans

    /**
     * Two loans of 3,000 at 12% for 3 months (EMI 1,020.07 each), both due on the 10th from 10 Sep 2026, and one
     * debit of 1,020.07 on 10 Oct. Before the fix both loans' October instalments were PAID by the same debit.
     */
    @Test
    void loan_status_never_counts_one_debit_for_two_loans() {
        Loan one = loan(1, "3000", "12", 3, LocalDate.of(2026, 9, 10));
        Loan two = loan(2, "3000", "12", 3, LocalDate.of(2026, 9, 10));
        expense(1, LocalDate.of(2026, 10, 10), "1020.07");

        List<InstalmentStatus> first = service.status(USER, one.getId()).instalments();
        List<InstalmentStatus> second = service.status(USER, two.getId()).instalments();

        assertThat(first).extracting(InstalmentStatus::status)
                .containsExactly(Status.MISSED, Status.PAID, Status.UPCOMING);
        assertThat(second).extracting(InstalmentStatus::status)
                .containsExactly(Status.MISSED, Status.DUE, Status.UPCOMING);
    }

    /**
     * Today 13 Oct 2026. Two loans of 3,000 at 12% / 3 months (EMI 1,020.07), dues 15 Sep, 15 Oct, 15 Nov. One early
     * debit of 1,020.07 on 12 Oct pays loan 1's October EMI only, so loan 2's 1,020.07 is still reserved.
     * Debits are read from 26 Sep (1 Oct - 5 days) to today, not from the first due date.
     */
    @Test
    void safe_to_spend_reserves_the_second_loans_emi_and_reads_only_this_months_window() {
        loan(1, "3000", "12", 3, LocalDate.of(2026, 9, 15));
        loan(2, "3000", "12", 3, LocalDate.of(2026, 9, 15));
        expense(1, LocalDate.of(2026, 10, 12), "1020.07");

        assertThat(service.upcomingUnpaidThisMonth(USER, TODAY, Money.INR)).isEqualTo(Money.inr("1020.07"));
        verify(ledger).liveExpenses(USER, LocalDate.of(2026, 9, 26), TODAY);
    }

    @Test
    void safe_to_spend_reads_no_debits_when_no_instalment_falls_in_the_window() {
        loan(1, "1000", "0", 2, LocalDate.of(2027, 1, 1));
        assertThat(service.upcomingUnpaidThisMonth(USER, TODAY, Money.INR).isZero()).isTrue();
        verify(ledger, never()).liveExpenses(any(), any(), any());
    }

    // ------------------------------------------------------------------ create-time limits

    private static CreateLoan create(String principal, String rate, int tenure, LocalDate firstDue) {
        return new CreateLoan("Car", Money.inr(principal), new BigDecimal(rate), tenure, firstDue, null);
    }

    /**
     * L1: LoanService rejects a non-positive EMI with a 400 before the database check can fire. With the EMI rounded
     * up that guard cannot trigger for a valid principal: the smallest terms still give one paisa.
     * 0.01 over 600 months at 0%: 0.01 / 600 = 0.0000166... -> 0.01.
     */
    @Test
    void the_smallest_terms_still_give_a_positive_emi() {
        assertThat(EmiCalculator.emi(Money.inr("0.01"), BigDecimal.ZERO, 600)).isEqualTo(Money.inr("0.01"));
        assertThat(EmiCalculator.emi(Money.inr("0.01"), new BigDecimal("0.0001"), 600)).isEqualTo(Money.inr("0.01"));
    }

    @Test
    void first_due_date_must_be_within_50_years_back_and_10_years_ahead_and_the_supported_range() {
        IdempotencyKey key = IdempotencyKey.of("k1");
        assertThatThrownBy(() -> service.create(USER, key, create("1000", "10", 12, LocalDate.of(1969, 12, 31))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.create(USER, key, create("1000", "10", 12, TODAY.minusYears(50).minusDays(1))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.create(USER, key, create("1000", "10", 12, TODAY.plusYears(10).plusDays(1))))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.create(USER, key, create("1000", "10", 12, LocalDate.MAX)))
                .isInstanceOf(DomainValidationException.class);
        verify(idempotent, never()).execute(any(), any(), any(), anyString(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void the_51st_loan_is_rejected_inside_the_idempotent_write() {
        when(loans.countByUserId(USER)).thenReturn((long) LoanService.MAX_LOANS_PER_USER);
        when(idempotent.execute(eq(USER), any(), any(), anyString(), any(), any())).thenAnswer(invocation -> {
            ((Consumer<UUID>) invocation.getArgument(4)).accept(UUID.randomUUID());
            return null;
        });
        // the boundary dates are accepted: exactly 50 years back and 10 years ahead pass the date check
        assertThatThrownBy(() -> service.create(USER, IdempotencyKey.of("k1"),
                create("1000", "10", 12, TODAY.plusYears(10))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("50 loans");
        assertThatThrownBy(() -> service.create(USER, IdempotencyKey.of("k2"),
                create("1000", "10", 12, TODAY.minusYears(50))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("50 loans");
    }
}
