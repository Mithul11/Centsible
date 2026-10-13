package com.centsible.core.ledger;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.LedgerCommands.Reverse;
import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import com.centsible.core.ledger.LedgerCommands.UpdateDetails;
import com.centsible.core.money.CurrencyMismatchException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Edge cases for {@link TransactionService} over the in-memory ledger, beyond {@link TransactionServiceTest}:
 * transfers at the smallest amount and across currencies or owners, reversals that restore non-zero
 * balances exactly, idempotency-key reuse across reversals, request normalisation in fingerprints,
 * split edits, search argument validation, and balances outside the NUMERIC(19,4) range.
 */
class TransactionServiceEdgeCaseTest {

    private static final LocalDate MARCH_10 = LocalDate.of(2026, 3, 10);
    private static final Currency USD = Currency.getInstance("USD");

    private InMemoryLedger ledger;
    private TransactionService service;
    private AccountService accounts;
    private final UUID userId = UUID.randomUUID();
    private final UUID otherUserId = UUID.randomUUID();
    private Account bank;
    private Account wallet;

    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        service = ledger.transactionService;
        accounts = ledger.accountService;
        bank = ledger.givenAccount(userId, AccountType.BANK);
        wallet = ledger.givenAccount(userId, AccountType.WALLET);
    }

    @Nested
    class Transfers {

        @Test
        void the_smallest_transfer_moves_both_balances_by_exactly_one_ten_thousandth() {
            TransactionView view = service.record(userId, key("tiny"), transfer(bank, wallet, "0.0001")).value();

            assertThat(balance(bank).toBigDecimal()).hasToString("-0.0001");
            assertThat(balance(wallet).toBigDecimal()).hasToString("0.0001");
            assertThat(ledger.entriesOf(view.id())).extracting(LedgerEntry::getAmount)
                    .containsExactlyInAnyOrder(Money.inr("-0.0001"), Money.inr("0.0001"));
        }

        @Test
        void the_largest_transfer_sums_to_zero() {
            TransactionView view = service.record(userId, key("max"),
                    transfer(bank, wallet, "999999999999999.9999")).value();

            List<Money> amounts = ledger.entriesOf(view.id()).stream().map(LedgerEntry::getAmount).toList();
            assertThat(Money.sum(amounts, Money.INR).isZero()).isTrue();
            assertThat(balance(wallet)).isEqualTo(Money.inr("999999999999999.9999"));
        }

        @Test
        void a_transfer_needs_a_destination() {
            assertThatThrownBy(() -> service.record(userId, key("t"), new RecordTransaction(TransactionKind.TRANSFER,
                    bank.getId(), null, Money.inr("1"), MARCH_10, null, null, null, null)))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("toAccountId is required for a transfer.");
            assertThatThrownBy(() -> service.record(userId, key("t"), transfer(bank, bank, "1")))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("A transfer needs two different accounts.");
            assertThat(ledger.entryRows).isEmpty();
            assertThat(ledger.idempotencyRows).isEmpty();
        }

        @Test
        void a_transfer_cannot_be_split() {
            assertThatThrownBy(() -> service.record(userId, key("t"), new RecordTransaction(TransactionKind.TRANSFER,
                    bank.getId(), wallet.getId(), Money.inr("10"), MARCH_10, null, null, null,
                    List.of(new SplitLine(Money.inr("10"), "Savings", null)))))
                    .isInstanceOf(DomainValidationException.class);
        }

        @Test
        void a_transfer_across_currencies_is_rejected_in_either_direction_and_posts_nothing() {
            Account usdAccount = givenAccount(userId, AccountType.BANK, USD);

            assertThatThrownBy(() -> service.record(userId, key("x1"), transfer(bank, usdAccount, "100.00")))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("Amount must be in the account's currency (USD).");
            assertThatThrownBy(() -> service.record(userId, key("x2"), new RecordTransaction(TransactionKind.TRANSFER,
                    usdAccount.getId(), bank.getId(), Money.of("100.00", USD), MARCH_10, null, null, null, null)))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("Amount must be in the account's currency (INR).");
            assertThat(ledger.entryRows).isEmpty();
            assertThat(ledger.transactionRows).isEmpty();
            assertThat(ledger.idempotencyRows).isEmpty();
        }

        @Test
        void a_transfer_between_two_usd_accounts_balances_in_usd() {
            Account usdBank = givenAccount(userId, AccountType.BANK, USD);
            Account usdCash = givenAccount(userId, AccountType.CASH, USD);

            service.record(userId, key("usd"), new RecordTransaction(TransactionKind.TRANSFER, usdBank.getId(),
                    usdCash.getId(), Money.of("12.34", USD), MARCH_10, null, null, null, null));

            assertThat(balance(usdBank)).isEqualTo(Money.of("-12.34", USD));
            assertThat(balance(usdCash)).isEqualTo(Money.of("12.34", USD));
        }

        @Test
        void a_transfer_to_another_users_account_posts_nothing_and_leaves_the_key_free() {
            Account foreign = ledger.givenAccount(otherUserId, AccountType.BANK);

            assertThatThrownBy(() -> service.record(userId, key("k"), transfer(bank, foreign, "500.00")))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessage("Account not found.");
            assertThat(ledger.entryRows).isEmpty();
            assertThat(ledger.idempotencyRows).isEmpty();
            assertThat(accounts.listAccounts(otherUserId)).extracting(AccountView::balance)
                    .containsExactly(Money.zeroInr());

            IdempotentResult<TransactionView> retried = service.record(userId, key("k"), transfer(bank, wallet, "500.00"));
            assertThat(retried.replayed()).isFalse();
            assertThat(balance(wallet)).isEqualTo(Money.inr("500.00"));
        }

        @Test
        void a_transfer_from_another_users_account_is_not_found() {
            Account foreign = ledger.givenAccount(otherUserId, AccountType.BANK);

            assertThatThrownBy(() -> service.record(userId, key("k"), transfer(foreign, wallet, "1.00")))
                    .isInstanceOf(NotFoundException.class);
            assertThat(ledger.entryRows).isEmpty();
        }

        @Test
        void the_external_account_cannot_be_a_transfer_destination_for_its_owner_or_anyone_else() {
            service.record(userId, key("seed"), expense(bank, "1.00"));
            Account external = externalAccountOf(userId);
            Account otherBank = ledger.givenAccount(otherUserId, AccountType.BANK);

            assertThatThrownBy(() -> service.record(userId, key("to-ext"), transfer(bank, external, "1.00")))
                    .isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> service.record(otherUserId, key("to-ext"), transfer(otherBank, external, "1.00")))
                    .isInstanceOf(NotFoundException.class);
            assertThat(ledger.entryRows).hasSize(2);
        }
    }

    @Nested
    class Reversals {

        @Test
        void reversal_returns_non_zero_balances_exactly_to_their_prior_values() {
            service.record(userId, key("salary"), income(bank, "10000.00"));
            service.record(userId, key("topup"), transfer(bank, wallet, "750.25"));
            Money bankBefore = balance(bank);
            Money walletBefore = balance(wallet);
            Money externalBefore = sumOf(externalAccountOf(userId));

            TransactionView expense = service.record(userId, key("odd"), expense(bank, "1234.5678")).value();
            TransactionView transfer = service.record(userId, key("move"), transfer(bank, wallet, "99.9999")).value();
            assertThat(balance(bank)).isEqualTo(Money.inr("7915.1823"));

            service.reverse(userId, expense.id(), key("rev-odd"), new Reverse(null, null));
            service.reverse(userId, transfer.id(), key("rev-move"), new Reverse(null, null));

            // 10000.00 - 750.25 = 9249.75 before; 9249.75 - 1234.5678 - 99.9999 = 7915.1823 in between.
            assertThat(balance(bank)).isEqualTo(bankBefore).isEqualTo(Money.inr("9249.75"));
            assertThat(balance(bank).toBigDecimal()).hasToString("9249.7500");
            assertThat(balance(wallet)).isEqualTo(walletBefore).isEqualTo(Money.inr("750.25"));
            assertThat(sumOf(externalAccountOf(userId))).isEqualTo(externalBefore).isEqualTo(Money.inr("-10000.00"));
        }

        @Test
        void reversal_copies_category_tags_and_splits_so_category_totals_net_out() {
            TransactionView original = service.record(userId, key("o"), new RecordTransaction(TransactionKind.EXPENSE,
                    bank.getId(), null, Money.inr("1000.00"), MARCH_10, "Big Bazaar", "Shopping", List.of("Monthly"),
                    List.of(new SplitLine(Money.inr("600"), "Groceries", null),
                            new SplitLine(Money.inr("400"), "Household", "soap")))).value();

            TransactionView reversal = service.reverse(userId, original.id(), key("r"), new Reverse(null, null)).value();

            assertThat(reversal.kind()).isEqualTo(TransactionKind.EXPENSE);
            assertThat(reversal.amount()).isEqualTo(Money.inr("1000.00"));
            assertThat(reversal.category()).isEqualTo("Shopping");
            assertThat(reversal.tags()).containsExactly("monthly");
            assertThat(reversal.splits()).containsExactly(
                    new SplitLine(Money.inr("600.00"), "Groceries", null),
                    new SplitLine(Money.inr("400.00"), "Household", "soap"));
            assertThat(reversal.description()).isEqualTo("Reversal");
            assertThat(reversal.reversesTransactionId()).isEqualTo(original.id());
            assertThat(reversal.reversedByTransactionId()).isNull();
        }

        @Test
        void a_negative_opening_balance_can_be_reversed_back_to_zero() {
            AccountView card = accounts.createAccount(userId, key("card"), new LedgerCommands.CreateAccount("Card",
                    AccountType.CARD, null, Money.inr("-4500.00"), LocalDate.of(2026, 3, 1))).value();
            LedgerTransaction opening = ledger.transactionRows.values().stream()
                    .filter(transaction -> transaction.getKind() == TransactionKind.OPENING_BALANCE)
                    .findFirst().orElseThrow();

            TransactionView reversal = service.reverse(userId, opening.getId(), key("undo-opening"),
                    new Reverse(null, "Wrong dues")).value();

            assertThat(reversal.kind()).isEqualTo(TransactionKind.OPENING_BALANCE);
            assertThat(reversal.amount()).isEqualTo(Money.inr("-4500.00"));
            assertThat(ledger.entriesOf(reversal.id())).extracting(LedgerEntry::getAmount)
                    .containsExactlyInAnyOrder(Money.inr("4500.00"), Money.inr("-4500.00"));
            assertThat(accounts.getAccount(userId, card.id()).balance()).isEqualTo(Money.zeroInr());
        }

        @Test
        void reversing_a_reversal_is_a_conflict_and_posts_nothing() {
            TransactionView original = service.record(userId, key("o"), expense(bank, "10.00")).value();
            TransactionView reversal = service.reverse(userId, original.id(), key("r1"), new Reverse(null, null)).value();
            int entriesBefore = ledger.entryRows.size();

            assertThatThrownBy(() -> service.reverse(userId, reversal.id(), key("r2"), new Reverse(null, null)))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("A reversal cannot be reversed; record a new transaction instead.");
            assertThat(ledger.entryRows).hasSize(entriesBefore);
            assertThat(balance(bank)).isEqualTo(Money.zeroInr());
        }

        @Test
        void a_reversal_key_reused_for_another_transaction_is_rejected() {
            TransactionView first = service.record(userId, key("a"), expense(bank, "10.00")).value();
            TransactionView second = service.record(userId, key("b"), expense(bank, "20.00")).value();
            service.reverse(userId, first.id(), key("rev"), new Reverse(null, null));

            assertThatThrownBy(() -> service.reverse(userId, second.id(), key("rev"), new Reverse(null, null)))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThat(service.get(userId, second.id()).reversedByTransactionId()).isNull();
            assertThat(balance(bank)).isEqualTo(Money.inr("-20.00"));
        }

        @Test
        void a_reversal_retry_with_a_different_reason_or_date_is_rejected() {
            TransactionView original = service.record(userId, key("a"), expense(bank, "10.00")).value();
            service.reverse(userId, original.id(), key("rev"), new Reverse(null, "Duplicate"));

            assertThatThrownBy(() -> service.reverse(userId, original.id(), key("rev"), new Reverse(null, "Other")))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThatThrownBy(() -> service.reverse(userId, original.id(), key("rev"),
                    new Reverse(LocalDate.of(2026, 3, 11), "Duplicate")))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            // Same reason with surrounding whitespace is the same request.
            assertThat(service.reverse(userId, original.id(), key("rev"), new Reverse(null, "  Duplicate ")).replayed())
                    .isTrue();
        }

        @Test
        void a_rejected_reversal_does_not_consume_its_key() {
            TransactionView first = service.record(userId, key("a"), expense(bank, "10.00")).value();
            TransactionView second = service.record(userId, key("b"), expense(bank, "20.00")).value();
            service.reverse(userId, first.id(), key("rev-1"), new Reverse(null, null));

            assertThatThrownBy(() -> service.reverse(userId, first.id(), key("rev-2"), new Reverse(null, null)))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("This transaction has already been reversed.");

            IdempotentResult<TransactionView> reused = service.reverse(userId, second.id(), key("rev-2"),
                    new Reverse(null, null));
            assertThat(reused.replayed()).isFalse();
            assertThat(reused.value().reversesTransactionId()).isEqualTo(second.id());
            assertThat(balance(bank)).isEqualTo(Money.zeroInr());
        }

        @Test
        void another_users_reversal_attempt_posts_nothing_and_leaves_the_original_unreversed() {
            TransactionView mine = service.record(userId, key("mine"), expense(bank, "10.00")).value();
            int entriesBefore = ledger.entryRows.size();

            assertThatThrownBy(() -> service.reverse(otherUserId, mine.id(), key("steal"), new Reverse(null, null)))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessage("Transaction not found.");
            assertThat(ledger.entryRows).hasSize(entriesBefore);
            assertThat(ledger.idempotencyRows.values()).noneMatch(record -> record.getUserId().equals(otherUserId));
            assertThat(service.get(userId, mine.id()).reversedByTransactionId()).isNull();
            assertThat(balance(bank)).isEqualTo(Money.inr("-10.00"));
        }

        @Test
        void reversing_an_unknown_transaction_is_not_found() {
            assertThatThrownBy(() -> service.reverse(userId, UUID.randomUUID(), key("r"), new Reverse(null, null)))
                    .isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    class IdempotentRetries {

        @Test
        void tags_in_another_order_and_case_are_the_same_request() {
            service.record(userId, key("k"), withTags(List.of("Food", "trip")));

            IdempotentResult<TransactionView> retry = service.record(userId, key("k"), withTags(List.of("TRIP", " food ")));

            assertThat(retry.replayed()).isTrue();
            assertThat(ledger.transactionRows).hasSize(1);
        }

        @Test
        void surrounding_whitespace_in_text_fields_is_the_same_request() {
            service.record(userId, key("k"), new RecordTransaction(TransactionKind.EXPENSE, bank.getId(), null,
                    Money.inr("10"), MARCH_10, "Lunch", "Food", null, null));

            assertThat(service.record(userId, key("k"), new RecordTransaction(TransactionKind.EXPENSE, bank.getId(),
                    null, Money.inr("10.0000"), MARCH_10, "  Lunch ", " Food", List.of(), List.of())).replayed()).isTrue();
        }

        @Test
        void split_amounts_at_another_scale_are_the_same_request() {
            service.record(userId, key("k"), splitExpense("700", "300"));

            assertThat(service.record(userId, key("k"), splitExpense("700.0000", "300.00")).replayed()).isTrue();
            assertThat(ledger.transactionRows).hasSize(1);
        }

        @Test
        void splits_in_another_order_are_a_different_request() {
            service.record(userId, key("k"), splitExpense("700", "300"));

            // The same two lines, listed B first. Line order is stored, so this is not a retry.
            RecordTransaction reordered = new RecordTransaction(TransactionKind.EXPENSE, bank.getId(), null,
                    Money.inr("1000.00"), MARCH_10, "Split", null, null,
                    List.of(new SplitLine(Money.inr("300"), "B", null), new SplitLine(Money.inr("700"), "A", null)));
            assertThatThrownBy(() -> service.record(userId, key("k"), reordered))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
        }

        @Test
        void any_change_to_kind_account_date_or_text_is_a_different_request() {
            service.record(userId, key("k"), expense(bank, "10.00"));

            assertThatThrownBy(() -> service.record(userId, key("k"), income(bank, "10.00")))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThatThrownBy(() -> service.record(userId, key("k"), expense(wallet, "10.00")))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThatThrownBy(() -> service.record(userId, key("k"), new RecordTransaction(TransactionKind.EXPENSE,
                    bank.getId(), null, Money.inr("10.00"), MARCH_10.plusDays(1), "Test", null, null, null)))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThatThrownBy(() -> service.record(userId, key("k"), new RecordTransaction(TransactionKind.EXPENSE,
                    bank.getId(), null, Money.inr("10.00"), MARCH_10, "Other", null, null, null)))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThat(ledger.transactionRows).hasSize(1);
            assertThat(balance(bank)).isEqualTo(Money.inr("-10.00"));
        }

        @Test
        void a_transaction_key_cannot_be_reused_for_a_reversal() {
            TransactionView original = service.record(userId, key("k"), expense(bank, "10.00")).value();

            assertThatThrownBy(() -> service.reverse(userId, original.id(), key("k"), new Reverse(null, null)))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThat(balance(bank)).isEqualTo(Money.inr("-10.00"));
        }

        @Test
        void a_replay_returns_an_equal_view_including_splits_and_tags() {
            RecordTransaction command = new RecordTransaction(TransactionKind.INCOME, bank.getId(), null,
                    Money.inr("85000"), MARCH_10, "Salary", "Income", List.of("work"),
                    List.of(new SplitLine(Money.inr("80000"), "Salary", null),
                            new SplitLine(Money.inr("5000"), "Bonus", null)));

            TransactionView first = service.record(userId, key("salary"), command).value();
            TransactionView replay = service.record(userId, key("salary"), command).value();

            assertThat(replay).isEqualTo(first);
            assertThat(balance(bank)).isEqualTo(Money.inr("85000.00"));
        }
    }

    @Nested
    class DetailEdits {

        @Test
        void splits_can_be_cleared_with_an_empty_list() {
            TransactionView view = service.record(userId, key("k"), splitExpense("700", "300")).value();

            TransactionView cleared = service.updateDetails(userId, view.id(),
                    new UpdateDetails(view.version(), null, null, null, List.of()));

            assertThat(cleared.splits()).isEmpty();
            assertThat(cleared.amount()).isEqualTo(Money.inr("1000.00"));
        }

        @Test
        void an_edit_with_splits_one_paisa_over_is_rejected_and_changes_nothing() {
            TransactionView view = service.record(userId, key("k"), splitExpense("700", "300")).value();

            assertThatThrownBy(() -> service.updateDetails(userId, view.id(), new UpdateDetails(view.version(),
                    "Changed", "Changed", List.of("x"),
                    List.of(new SplitLine(Money.inr("700.01"), "A", null), new SplitLine(Money.inr("300"), "B", null)))))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("Splits sum to 1000.01 but the transaction amount is 1000.00.");

            TransactionView stored = service.get(userId, view.id());
            assertThat(stored.description()).isEqualTo("Split");
            assertThat(stored.tags()).isEmpty();
            assertThat(stored.splits()).extracting(SplitLine::amount)
                    .containsExactly(Money.inr("700.00"), Money.inr("300.00"));
        }

        @Test
        void an_edit_cannot_split_a_transfer_or_use_another_currency() {
            TransactionView transfer = service.record(userId, key("t"), transfer(bank, wallet, "10.00")).value();
            TransactionView expense = service.record(userId, key("e"), expense(bank, "10.00")).value();

            assertThatThrownBy(() -> service.updateDetails(userId, transfer.id(), new UpdateDetails(transfer.version(),
                    null, null, null, List.of(new SplitLine(Money.inr("10.00"), "Savings", null)))))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("Only expenses and income can be split.");
            assertThatThrownBy(() -> service.updateDetails(userId, expense.id(), new UpdateDetails(expense.version(),
                    null, null, null, List.of(new SplitLine(Money.of("10.00", USD), "Food", null)))))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("Splits must be in the transaction's currency.");
        }

        @Test
        void a_stale_version_is_rejected_before_any_validation() {
            TransactionView view = service.record(userId, key("k"), expense(bank, "100.00")).value();

            // Even an invalid edit reports the conflict first, so the client knows to reload.
            assertThatThrownBy(() -> service.updateDetails(userId, view.id(), new UpdateDetails(view.version() - 1,
                    null, null, null, List.of(new SplitLine(Money.inr("1"), null, null)))))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("The transaction was changed by another request; reload and try again.");
        }

        @Test
        void an_edit_never_changes_the_amount_or_the_balances() {
            TransactionView view = service.record(userId, key("k"), expense(bank, "100.00")).value();

            service.updateDetails(userId, view.id(), new UpdateDetails(view.version(), "Dinner", "Food", null,
                    List.of(new SplitLine(Money.inr("33.34"), "Food", null),
                            new SplitLine(Money.inr("33.33"), "Food", null),
                            new SplitLine(Money.inr("33.33"), "Drinks", null))));

            assertThat(balance(bank)).isEqualTo(Money.inr("-100.00"));
            assertThat(ledger.entriesOf(view.id())).hasSize(2);
        }
    }

    @Nested
    class SearchArguments {

        @BeforeEach
        void emptyRepository() {
            when(ledger.transactions.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        }

        @Test
        void page_and_size_bounds_are_enforced() {
            assertThatThrownBy(() -> service.search(userId, null, -1, 20))
                    .isInstanceOf(DomainValidationException.class).hasMessage("page must not be negative.");
            assertThatThrownBy(() -> service.search(userId, null, 0, 0))
                    .isInstanceOf(DomainValidationException.class).hasMessage("size must be between 1 and 100.");
            assertThatThrownBy(() -> service.search(userId, null, 0, 101))
                    .isInstanceOf(DomainValidationException.class);
            verify(ledger.transactions, never()).findAll(any(Specification.class), any(Pageable.class));
        }

        @Test
        void the_largest_page_is_allowed_and_sorted_newest_first() {
            service.search(userId, null, 3, 100);

            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            verify(ledger.transactions).findAll(any(Specification.class), pageable.capture());
            assertThat(pageable.getValue().getPageNumber()).isEqualTo(3);
            assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
            assertThat(pageable.getValue().getSort()).containsExactly(Sort.Order.desc("transactionDate"),
                    Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
        }

        @Test
        void a_reversed_date_range_is_rejected_but_a_single_day_is_allowed() {
            assertThatThrownBy(() -> service.search(userId, new TransactionFilter(MARCH_10, MARCH_10.minusDays(1),
                    null, null, null, null), 0, 20))
                    .isInstanceOf(DomainValidationException.class).hasMessage("from must not be after to.");

            assertThatCode(() -> service.search(userId, new TransactionFilter(MARCH_10, MARCH_10, null, null, null,
                    null), 0, 20)).doesNotThrowAnyException();
        }

        @Test
        void amount_bounds_compare_by_value_not_scale() {
            assertThatThrownBy(() -> service.search(userId, new TransactionFilter(null, null, null, null,
                    Money.inr("200.0001"), Money.inr("200")), 0, 20))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("minAmount must not be greater than maxAmount.");

            assertThatCode(() -> service.search(userId, new TransactionFilter(null, null, null, null,
                    Money.inr("200.0000"), Money.inr("200")), 0, 20)).doesNotThrowAnyException();
        }

        @Test
        void amount_bounds_in_two_currencies_are_rejected() {
            assertThatThrownBy(() -> service.search(userId, new TransactionFilter(null, null, null, null,
                    Money.inr("1"), Money.of("2", USD)), 0, 20))
                    .isInstanceOf(CurrencyMismatchException.class);
        }

        @Test
        void an_over_long_category_filter_is_rejected() {
            assertThatThrownBy(() -> service.search(userId, new TransactionFilter(null, null, "x".repeat(65), null,
                    null, null), 0, 20)).isInstanceOf(DomainValidationException.class);
        }
    }

    @Nested
    class Numeric19x4Balances {

        /**
         * BUG: each transaction fits NUMERIC(19,4), but nothing stops an account's derived balance from
         * leaving that range. Once it does, {@code Money.of(sum)} throws {@code ArithmeticException} on
         * every read, so getAccount and listAccounts fail for that user (HTTP 500) until the entry is reversed.
         * Either the write should be rejected, or reads must cope; both satisfy this test.
         */
        @Test
        void a_balance_beyond_numeric_19_4_never_makes_accounts_unreadable() {
            service.record(userId, key("max"), income(bank, "999999999999999.9999"));
            try {
                service.record(userId, key("one-more"), income(bank, "0.0001"));
            } catch (DomainValidationException rejected) {
                // An acceptable fix: refuse the write that would overflow the balance.
            }

            assertThatCode(() -> accounts.listAccounts(userId)).doesNotThrowAnyException();
            assertThatCode(() -> accounts.getAccount(userId, bank.getId())).doesNotThrowAnyException();
        }
    }

    // ---------------------------------------------------------------- helpers

    private Account givenAccount(UUID owner, AccountType type, Currency currency) {
        Account account = new Account(UUID.randomUUID(), owner, type.name() + " " + currency, type, currency,
                InMemoryLedger.NOW);
        ledger.accountRows.put(account.getId(), account);
        return account;
    }

    private Account externalAccountOf(UUID owner) {
        return ledger.accountRows.values().stream()
                .filter(account -> account.getUserId().equals(owner) && account.getType() == AccountType.EXTERNAL)
                .findFirst().orElseThrow();
    }

    private Money balance(Account account) {
        return accounts.getAccount(account.getUserId(), account.getId()).balance();
    }

    private Money sumOf(Account account) {
        return Money.sum(ledger.entryRows.values().stream()
                .filter(entry -> entry.getAccountId().equals(account.getId()))
                .map(LedgerEntry::getAmount).toList(), account.getCurrency());
    }

    private static RecordTransaction expense(Account account, String amount) {
        return new RecordTransaction(TransactionKind.EXPENSE, account.getId(), null, Money.inr(amount), MARCH_10,
                "Test", null, null, null);
    }

    private static RecordTransaction income(Account account, String amount) {
        return new RecordTransaction(TransactionKind.INCOME, account.getId(), null, Money.inr(amount), MARCH_10,
                "Test", null, null, null);
    }

    private static RecordTransaction transfer(Account from, Account to, String amount) {
        return new RecordTransaction(TransactionKind.TRANSFER, from.getId(), to.getId(), Money.inr(amount), MARCH_10,
                null, null, null, null);
    }

    private RecordTransaction withTags(List<String> tags) {
        return new RecordTransaction(TransactionKind.EXPENSE, bank.getId(), null, Money.inr("10.00"), MARCH_10,
                "Test", null, tags, null);
    }

    private RecordTransaction splitExpense(String first, String second) {
        return new RecordTransaction(TransactionKind.EXPENSE, bank.getId(), null, Money.inr("1000.00"), MARCH_10,
                "Split", null, null,
                List.of(new SplitLine(Money.inr(first), "A", null), new SplitLine(Money.inr(second), "B", null)));
    }

    private static IdempotencyKey key(String value) {
        return IdempotencyKey.of(value);
    }
}
