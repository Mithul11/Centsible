package com.centsible.core.loan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.loan.EmiMatcher.InstalmentStatus;
import com.centsible.core.loan.EmiMatcher.Status;
import com.centsible.core.loan.LoanService.LoanStatusView;
import com.centsible.core.loan.PrepaymentSimulator.PrepaymentResult;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link LoanService} with its repositories and the ledger reader mocked (Docker, and so Postgres, is not available
 * for these tests; the database-backed path is in PlanningIT). Covers account filtering of EMI debits, the debit
 * date range read from the ledger, what safe-to-spend reserves, and user scoping.
 *
 * <p>Reversed debits are excluded by {@link LedgerReader#liveExpenses}'s query, so they can only be tested against
 * Postgres (PlanningIT).
 */
class LoanServiceTest {

    private static final UUID USER = new UUID(1, 1);
    private static final UUID OTHER_USER = new UUID(1, 2);
    // 2026-10-12T20:00Z is 13 Oct 2026 01:30 in India
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-12T20:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 13);

    private final LoanRepository loans = mock(LoanRepository.class);
    private final LoanInstalmentRepository instalments = mock(LoanInstalmentRepository.class);
    private final LedgerReader ledger = mock(LedgerReader.class);
    private final LoanService service = new LoanService(loans, instalments, ledger, mock(IdempotentExecutor.class),
            CLOCK);

    private final List<Loan> userLoans = new ArrayList<>();
    private final List<TransactionView> expenses = new ArrayList<>();

    @BeforeEach
    void wireMocks() {
        when(loans.findByUserIdOrderByCreatedAtAscIdAsc(USER)).thenReturn(userLoans);
        when(ledger.liveExpenses(eq(USER), any(), any())).thenReturn(expenses);
    }

    private Loan loan(int n, Money principal, String rate, int tenure, LocalDate firstDue, UUID accountId) {
        UUID id = new UUID(2, n);
        BigDecimal r = new BigDecimal(rate);
        List<ScheduledInstalment> rows = EmiCalculator.schedule(principal, r, tenure, firstDue);
        Loan loan = new Loan(id, USER, "Loan " + n, principal, r, tenure, firstDue,
                EmiCalculator.emi(principal, r, tenure), accountId, "key-" + n, Instant.EPOCH);
        when(loans.findByIdAndUserId(id, USER)).thenReturn(Optional.of(loan));
        when(loans.findByIdAndUserId(id, OTHER_USER)).thenReturn(Optional.empty());
        when(instalments.findByUserIdAndLoanIdOrderByInstalmentNoAsc(USER, id))
                .thenReturn(rows.stream().map(row -> new LoanInstalment(id, USER, row)).toList());
        userLoans.add(loan);
        return loan;
    }

    private void expense(int n, UUID accountId, LocalDate date, String amount) {
        expenses.add(new TransactionView(new UUID(3, n), TransactionKind.EXPENSE, accountId, null, Money.inr(amount),
                date, "NACH EMI", "EMI", List.of(), List.of(), null, null, Instant.EPOCH, Instant.EPOCH, 0));
    }

    /**
     * 3,000 at 12% for 3 months (EMI 1,020.07), debited from account A, dues 10 Sep, 10 Oct, 10 Nov 2026.
     * 10 Sep: an exact debit from account B (not the loan's account) -> ignored, instalment 1 MISSED.
     * 10 Oct: exact debit from account A -> PAID. 10 Nov: UPCOMING.
     * Debits are read from 5 Sep (first due - 5 days) to today, 13 Oct.
     * Two instalments are due on or before today, so the scheduled outstanding is row 2's closing balance, 1,009.96.
     */
    @Test
    void debits_from_another_account_do_not_pay_a_loan_tied_to_an_account() {
        UUID accountA = new UUID(4, 1);
        UUID accountB = new UUID(4, 2);
        Loan loan = loan(1, Money.inr("3000"), "12", 3, LocalDate.of(2026, 9, 10), accountA);
        expense(1, accountB, LocalDate.of(2026, 9, 10), "1020.07");
        expense(2, accountA, LocalDate.of(2026, 10, 10), "1020.07");

        LoanStatusView status = service.status(USER, loan.getId());

        verify(ledger).liveExpenses(USER, LocalDate.of(2026, 9, 5), TODAY);
        assertThat(status.asOf()).isEqualTo(TODAY);
        assertThat(status.instalments()).extracting(InstalmentStatus::status)
                .containsExactly(Status.MISSED, Status.PAID, Status.UPCOMING);
        assertThat(status.instalments().get(1).matchedDebit().transactionId()).isEqualTo(new UUID(3, 2));
        assertThat(status.missed()).singleElement()
                .satisfies(missed -> assertThat(missed.instalment().number()).isEqualTo(1));
        assertThat(status.instalmentsDue()).isEqualTo(2);
        assertThat(status.instalmentsPaid()).isEqualTo(1);
        assertThat(status.scheduledOutstanding()).isEqualTo(Money.inr("1009.96"));
    }

    @Test
    void without_an_account_any_of_the_users_accounts_can_pay() {
        Loan loan = loan(1, Money.inr("3000"), "12", 3, LocalDate.of(2026, 9, 10), null);
        expense(1, new UUID(4, 2), LocalDate.of(2026, 9, 10), "1020.07");
        expense(2, new UUID(4, 3), LocalDate.of(2026, 10, 10), "1020.07");

        assertThat(service.status(USER, loan.getId()).instalments()).extracting(InstalmentStatus::status)
                .containsExactly(Status.PAID, Status.PAID, Status.UPCOMING);
    }

    @Test
    void debit_range_stops_at_the_last_possible_payment_date_for_a_finished_loan() {
        // dues 1 Jan, 1 Feb 2026: read from 27 Dec 2025 to 6 Feb 2026 (last due + 5), not to today
        Loan loan = loan(1, Money.inr("1000"), "0", 2, LocalDate.of(2026, 1, 1), null);
        service.status(USER, loan.getId());
        verify(ledger).liveExpenses(USER, LocalDate.of(2025, 12, 27), LocalDate.of(2026, 2, 6));
    }

    @Test
    void a_loan_starting_well_in_the_future_reads_no_debits() {
        // from = 1 Jan 2027 - 5 days is after today: nothing is read, every instalment is UPCOMING
        Loan loan = loan(1, Money.inr("1000"), "0", 2, LocalDate.of(2027, 1, 1), null);
        LoanStatusView status = service.status(USER, loan.getId());
        org.mockito.Mockito.verify(ledger, org.mockito.Mockito.never()).liveExpenses(any(), any(), any());
        assertThat(status.instalments()).extracting(InstalmentStatus::status)
                .containsExactly(Status.UPCOMING, Status.UPCOMING);
        assertThat(status.scheduledOutstanding()).isEqualTo(Money.inr("1000"));
    }

    /**
     * Today 13 Oct 2026. What safe-to-spend holds back for the rest of October:
     * <ul>
     *   <li>Loan 1: 3,000 / 12% / 3, dues 15 Sep, 15 Oct, 15 Nov (EMI 1,020.07); 15 Oct already paid early on 12 Oct
     *       -> nothing reserved.</li>
     *   <li>Loan 2: 6,000 / 12% / 3, dues 25th; EMI = 6,000 * 0.01 * 1.030301 / 0.030301 = 2,040.1326... -> 2,040.14
     *       (rounded up); 25 Oct is instalment 2, unpaid -> 2,040.14 reserved.</li>
     *   <li>Loan 3: 1,000 / 0% / 2, dues 13 Sep and 13 Oct (today): 500.00 reserved.</li>
     *   <li>Loan 4: 2,000 / 0% / 2, dues 5 Sep and 5 Oct, unpaid and past their grace: not reserved (only dues from
     *       today on count).</li>
     *   <li>Loan 5: in USD -> not part of an INR total.</li>
     * </ul>
     * Total = 2,040.14 + 500.00 = 2,540.14.
     */
    @Test
    void upcoming_unpaid_emis_this_month_exclude_early_paid_past_due_and_other_currencies() {
        UUID a1 = new UUID(4, 1);
        loan(1, Money.inr("3000"), "12", 3, LocalDate.of(2026, 9, 15), a1);
        loan(2, Money.inr("6000"), "12", 3, LocalDate.of(2026, 9, 25), new UUID(4, 2));
        loan(3, Money.inr("1000"), "0", 2, LocalDate.of(2026, 9, 13), new UUID(4, 3));
        loan(4, Money.inr("2000"), "0", 2, LocalDate.of(2026, 9, 5), new UUID(4, 4));
        loan(5, Money.of("1000", Currency.getInstance("USD")), "0", 1, LocalDate.of(2026, 10, 20), null);
        expense(1, a1, LocalDate.of(2026, 9, 15), "1020.07");
        expense(2, a1, LocalDate.of(2026, 10, 12), "1020.07");

        assertThat(EmiCalculator.emi(Money.inr("6000"), new BigDecimal("12"), 3)).isEqualTo(Money.inr("2040.14"));
        assertThat(service.upcomingUnpaidThisMonth(USER, TODAY, Money.INR)).isEqualTo(Money.inr("2540.14"));
    }

    @Test
    void another_users_loan_is_not_found_everywhere() {
        Loan loan = loan(1, Money.inr("3000"), "12", 3, LocalDate.of(2026, 9, 10), null);
        UUID id = loan.getId();
        assertThatThrownBy(() -> service.get(OTHER_USER, id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.status(OTHER_USER, id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.scheduleOf(OTHER_USER, id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.simulatePrepayment(OTHER_USER, id, Money.inr("100"), null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void prepayment_defaults_to_after_the_instalments_already_due() {
        // dues 10 Sep, 10 Oct, 10 Nov; two are due on or before 13 Oct -> after instalment 2, outstanding 1,009.96
        Loan loan = loan(1, Money.inr("3000"), "12", 3, LocalDate.of(2026, 9, 10), null);
        PrepaymentResult result = service.simulatePrepayment(USER, loan.getId(), Money.inr("500"), null);
        assertThat(result.outstandingBefore()).isEqualTo(Money.inr("1009.96"));
        assertThat(result.interestSaved()).isEqualTo(Money.inr("5.00"));
    }

    @Test
    void prepayment_default_is_capped_at_the_last_instalment_for_a_fully_due_loan() {
        // dues 13 Sep and 13 Oct are both due: min(2, n - 1 = 1) = after 1, outstanding = 500.00
        Loan loan = loan(1, Money.inr("1000"), "0", 2, LocalDate.of(2026, 9, 13), null);
        PrepaymentResult result = service.simulatePrepayment(USER, loan.getId(), Money.inr("100"), null);
        assertThat(result.outstandingBefore()).isEqualTo(Money.inr("500.00"));
    }

    @Test
    void prepayment_in_another_currency_is_rejected() {
        Loan loan = loan(1, Money.inr("3000"), "12", 3, LocalDate.of(2026, 9, 10), null);
        assertThatThrownBy(() -> service.simulatePrepayment(USER, loan.getId(),
                Money.of("100", Currency.getInstance("USD")), 0)).isInstanceOf(DomainValidationException.class);
    }
}
