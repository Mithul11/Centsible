package com.centsible.core.ledger;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.LedgerCommands.Reverse;
import com.centsible.core.ledger.LedgerCommands.UpdateDetails;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionServiceTest {

    private static final LocalDate MARCH_10 = LocalDate.of(2026, 3, 10);

    private InMemoryLedger ledger;
    private TransactionService service;
    private final UUID userId = UUID.randomUUID();
    private final UUID otherUserId = UUID.randomUUID();
    private Account bank;
    private Account wallet;

    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        service = ledger.transactionService;
        bank = ledger.givenAccount(userId, AccountType.BANK);
        wallet = ledger.givenAccount(userId, AccountType.WALLET);
    }

    @Test
    void expense_posts_two_entries_that_sum_to_zero() {
        TransactionView view = service.record(userId, key("k1"), expense(bank.getId(), "1499.50")).value();

        assertThat(view.amount()).isEqualTo(Money.inr("1499.50"));
        assertThat(view.kind()).isEqualTo(TransactionKind.EXPENSE);
        assertThat(view.toAccountId()).isNull();
        List<LedgerEntry> entries = ledger.entriesOf(view.id());
        assertThat(entries).extracting(LedgerEntry::getAmount)
                .containsExactlyInAnyOrder(Money.inr("-1499.50"), Money.inr("1499.50"));
        assertThat(entries).allMatch(entry -> entry.getEntryDate().equals(MARCH_10));
        assertThat(balance(bank)).isEqualTo(Money.inr("-1499.50"));
    }

    @Test
    void transfer_moves_money_between_own_accounts_without_touching_external() {
        TransactionView view = service.record(userId, key("t1"), new RecordTransaction(TransactionKind.TRANSFER,
                bank.getId(), wallet.getId(), Money.inr("2000"), MARCH_10, "Top-up", null, null, null)).value();

        assertThat(view.toAccountId()).isEqualTo(wallet.getId());
        List<LedgerEntry> entries = ledger.entriesOf(view.id());
        assertThat(entries).hasSize(2);
        assertThat(Money.sum(entries.stream().map(LedgerEntry::getAmount).toList(), Money.INR).isZero()).isTrue();
        assertThat(balance(bank)).isEqualTo(Money.inr("-2000.00"));
        assertThat(balance(wallet)).isEqualTo(Money.inr("2000.00"));
        assertThat(ledger.accountRows.values()).noneMatch(account -> account.getType() == AccountType.EXTERNAL);
    }

    @Test
    void retry_with_the_same_key_returns_the_original_and_posts_nothing() {
        RecordTransaction command = expense(bank.getId(), "250.00");
        IdempotentResult<TransactionView> first = service.record(userId, key("same"), command);
        IdempotentResult<TransactionView> retry = service.record(userId, key("same"), command);

        assertThat(first.replayed()).isFalse();
        assertThat(retry.replayed()).isTrue();
        assertThat(retry.value()).isEqualTo(first.value());
        assertThat(ledger.transactionRows).hasSize(1);
        assertThat(ledger.entryRows).hasSize(2);
        assertThat(balance(bank)).isEqualTo(Money.inr("-250.00"));
    }

    @Test
    void retry_with_a_differently_scaled_amount_is_the_same_request() {
        service.record(userId, key("scale"), expense(bank.getId(), "10.0"));
        IdempotentResult<TransactionView> retry = service.record(userId, key("scale"), expense(bank.getId(), "10.00"));

        assertThat(retry.replayed()).isTrue();
        assertThat(ledger.transactionRows).hasSize(1);
    }

    @Test
    void reusing_a_key_for_a_different_request_is_rejected() {
        service.record(userId, key("reuse"), expense(bank.getId(), "10.00"));

        assertThatThrownBy(() -> service.record(userId, key("reuse"), expense(bank.getId(), "10.01")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(ledger.transactionRows).hasSize(1);
    }

    @Test
    void keys_are_scoped_per_user() {
        Account otherBank = ledger.givenAccount(otherUserId, AccountType.BANK);
        service.record(userId, key("shared"), expense(bank.getId(), "10.00"));
        IdempotentResult<TransactionView> other = service.record(otherUserId, key("shared"),
                expense(otherBank.getId(), "10.00"));

        assertThat(other.replayed()).isFalse();
        assertThat(ledger.transactionRows).hasSize(2);
    }

    @Test
    void a_failed_write_does_not_consume_the_key() {
        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> service.record(userId, key("retry-me"), expense(missing, "10.00")))
                .isInstanceOf(NotFoundException.class);

        assertThat(ledger.idempotencyRows).isEmpty();
        assertThat(service.record(userId, key("retry-me"), expense(bank.getId(), "10.00")).replayed()).isFalse();
    }

    @Test
    void another_users_account_is_not_found() {
        Account foreign = ledger.givenAccount(otherUserId, AccountType.BANK);

        assertThatThrownBy(() -> service.record(userId, key("x"), expense(foreign.getId(), "10.00")))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Account not found.");
        assertThatThrownBy(() -> service.record(userId, key("y"), new RecordTransaction(TransactionKind.TRANSFER,
                bank.getId(), foreign.getId(), Money.inr("10"), MARCH_10, null, null, null, null)))
                .isInstanceOf(NotFoundException.class);
        assertThat(ledger.entryRows).isEmpty();
    }

    @Test
    void the_external_account_cannot_be_used_directly() {
        service.record(userId, key("e1"), expense(bank.getId(), "1.00"));
        UUID external = ledger.accountRows.values().stream()
                .filter(account -> account.getType() == AccountType.EXTERNAL).findFirst().orElseThrow().getId();

        assertThatThrownBy(() -> service.record(userId, key("e2"), expense(external, "1.00")))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void another_users_transaction_is_not_found() {
        TransactionView mine = service.record(userId, key("mine"), expense(bank.getId(), "10.00")).value();

        assertThatThrownBy(() -> service.get(otherUserId, mine.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.reverse(otherUserId, mine.id(), key("r"), new Reverse(null, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.updateDetails(otherUserId, mine.id(),
                new UpdateDetails(0, null, "Food", null, null)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void validates_kind_amount_and_accounts() {
        assertThatThrownBy(() -> service.record(userId, key("a"), new RecordTransaction(TransactionKind.OPENING_BALANCE,
                bank.getId(), null, Money.inr("1"), MARCH_10, null, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.record(userId, key("b"), expense(bank.getId(), "0.00")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.record(userId, key("c"), new RecordTransaction(TransactionKind.TRANSFER,
                bank.getId(), bank.getId(), Money.inr("1"), MARCH_10, null, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.record(userId, key("d"), new RecordTransaction(TransactionKind.EXPENSE,
                bank.getId(), wallet.getId(), Money.inr("1"), MARCH_10, null, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.record(userId, key("e"), new RecordTransaction(TransactionKind.EXPENSE,
                bank.getId(), null, Money.of("1", Currency.getInstance("USD")), MARCH_10, null, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThat(ledger.idempotencyRows).isEmpty();
    }

    @Test
    void splits_must_sum_exactly_to_the_amount() {
        TransactionView view = service.record(userId, key("s1"), new RecordTransaction(TransactionKind.EXPENSE,
                bank.getId(), null, Money.inr("1000.00"), MARCH_10, "Big Bazaar", "Shopping", List.of("Monthly"),
                List.of(new SplitLine(Money.inr("700"), "Groceries", null),
                        new SplitLine(Money.inr("300.0"), "Household", null)))).value();

        assertThat(view.splits()).extracting(SplitLine::amount)
                .containsExactly(Money.inr("700.00"), Money.inr("300.00"));
        assertThat(view.tags()).containsExactly("monthly");

        assertThatThrownBy(() -> service.record(userId, key("s2"), new RecordTransaction(TransactionKind.EXPENSE,
                bank.getId(), null, Money.inr("1000.00"), MARCH_10, null, null, null,
                List.of(new SplitLine(Money.inr("700"), "Groceries", null),
                        new SplitLine(Money.inr("299.99"), "Household", null)))))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Splits sum to 999.99 but the transaction amount is 1000.00.");
    }

    @Test
    void reversal_posts_negated_entries_and_restores_the_balance() {
        TransactionView original = service.record(userId, key("o"), expense(bank.getId(), "1234.56")).value();
        TransactionView reversal = service.reverse(userId, original.id(), key("rev"),
                new Reverse(null, "Duplicate charge")).value();

        assertThat(reversal.reversesTransactionId()).isEqualTo(original.id());
        assertThat(reversal.date()).isEqualTo(MARCH_10);
        assertThat(reversal.description()).isEqualTo("Duplicate charge");
        assertThat(ledger.entriesOf(reversal.id())).extracting(LedgerEntry::getAmount)
                .containsExactlyInAnyOrder(Money.inr("1234.56"), Money.inr("-1234.56"));
        assertThat(balance(bank)).isEqualTo(Money.zeroInr());
        // The original is untouched: its entries are still there, and it now reports its reversal.
        assertThat(ledger.entriesOf(original.id())).hasSize(2);
        assertThat(service.get(userId, original.id()).reversedByTransactionId()).isEqualTo(reversal.id());
    }

    @Test
    void reversal_can_be_dated_on_the_correction_day() {
        TransactionView original = service.record(userId, key("o"), expense(bank.getId(), "50.00")).value();
        LocalDate later = LocalDate.of(2026, 3, 20);
        service.reverse(userId, original.id(), key("rev"), new Reverse(later, null));

        assertThat(ledger.accountService.getAccountAsOf(userId, bank.getId(), LocalDate.of(2026, 3, 19)).balance())
                .isEqualTo(Money.inr("-50.00"));
        assertThat(ledger.accountService.getAccountAsOf(userId, bank.getId(), later).balance())
                .isEqualTo(Money.zeroInr());
    }

    @Test
    void reversal_retry_is_idempotent() {
        TransactionView original = service.record(userId, key("o"), expense(bank.getId(), "99.99")).value();
        IdempotentResult<TransactionView> first = service.reverse(userId, original.id(), key("rev"), new Reverse(null, null));
        IdempotentResult<TransactionView> retry = service.reverse(userId, original.id(), key("rev"), new Reverse(null, null));

        assertThat(retry.replayed()).isTrue();
        assertThat(retry.value().id()).isEqualTo(first.value().id());
        assertThat(ledger.transactionRows).hasSize(2);
        assertThat(balance(bank)).isEqualTo(Money.zeroInr());
    }

    @Test
    void a_transaction_is_reversed_at_most_once() {
        TransactionView original = service.record(userId, key("o"), expense(bank.getId(), "10.00")).value();
        TransactionView reversal = service.reverse(userId, original.id(), key("rev1"), new Reverse(null, null)).value();

        assertThatThrownBy(() -> service.reverse(userId, original.id(), key("rev2"), new Reverse(null, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This transaction has already been reversed.");
        assertThatThrownBy(() -> service.reverse(userId, reversal.id(), key("rev3"), new Reverse(null, null)))
                .isInstanceOf(ConflictException.class);
        assertThat(balance(bank)).isEqualTo(Money.zeroInr());
    }

    @Test
    void transfer_reversal_restores_both_accounts() {
        TransactionView transfer = service.record(userId, key("t"), new RecordTransaction(TransactionKind.TRANSFER,
                bank.getId(), wallet.getId(), Money.inr("500.25"), MARCH_10, null, null, null, null)).value();
        service.reverse(userId, transfer.id(), key("tr"), new Reverse(null, null));

        assertThat(balance(bank)).isEqualTo(Money.zeroInr());
        assertThat(balance(wallet)).isEqualTo(Money.zeroInr());
    }

    @Test
    void details_update_checks_the_version_and_split_sum() {
        TransactionView view = service.record(userId, key("d"), expense(bank.getId(), "100.00")).value();

        TransactionView updated = service.updateDetails(userId, view.id(), new UpdateDetails(view.version(),
                "Dinner", "Food", List.of("Friends"),
                List.of(new SplitLine(Money.inr("60"), "Food", null), new SplitLine(Money.inr("40"), "Drinks", null))));
        assertThat(updated.category()).isEqualTo("Food");
        assertThat(updated.splits()).hasSize(2);
        assertThat(updated.amount()).isEqualTo(Money.inr("100.00"));

        assertThatThrownBy(() -> service.updateDetails(userId, view.id(),
                new UpdateDetails(view.version() + 1, null, null, null, null)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.updateDetails(userId, view.id(), new UpdateDetails(view.version(), null,
                null, null, List.of(new SplitLine(Money.inr("100.01"), "Food", null)))))
                .isInstanceOf(DomainValidationException.class);
    }

    private Money balance(Account account) {
        return ledger.accountService.getAccount(userId, account.getId()).balance();
    }

    private static RecordTransaction expense(UUID accountId, String amount) {
        return new RecordTransaction(TransactionKind.EXPENSE, accountId, null, Money.inr(amount), MARCH_10,
                "Test", null, null, null);
    }

    private static IdempotencyKey key(String value) {
        return IdempotencyKey.of(value);
    }
}
