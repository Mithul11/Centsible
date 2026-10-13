package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.LedgerCommands.CreateAccount;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountServiceTest {

    private InMemoryLedger ledger;
    private AccountService service;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        service = ledger.accountService;
    }

    @Test
    void new_account_without_opening_balance_has_zero_balance_and_no_entries() {
        AccountView view = service.createAccount(userId, IdempotencyKey.of("a1"),
                new CreateAccount("  HDFC Savings ", AccountType.BANK, null, null, null)).value();

        assertThat(view.name()).isEqualTo("HDFC Savings");
        assertThat(view.currency()).isEqualTo(Money.INR);
        assertThat(view.balance()).isEqualTo(Money.zeroInr());
        assertThat(ledger.entryRows).isEmpty();
    }

    @Test
    void opening_balance_is_posted_against_external_and_defaults_to_today_in_india() {
        // InMemoryLedger.NOW is 2026-03-15T06:30Z = 12:00 IST on 15 March.
        AccountView view = service.createAccount(userId, IdempotencyKey.of("a1"),
                new CreateAccount("HDFC", AccountType.BANK, Money.INR, Money.inr("25000.75"), null)).value();

        assertThat(view.balance()).isEqualTo(Money.inr("25000.75"));
        assertThat(service.getAccount(userId, view.id()).balance()).isEqualTo(Money.inr("25000.75"));
        LedgerTransaction opening = ledger.transactionRows.values().iterator().next();
        assertThat(opening.getKind()).isEqualTo(TransactionKind.OPENING_BALANCE);
        assertThat(opening.getTransactionDate()).isEqualTo(LocalDate.of(2026, 3, 15));
        assertThat(ledger.entriesOf(opening.getId())).extracting(LedgerEntry::getAmount)
                .containsExactlyInAnyOrder(Money.inr("25000.75"), Money.inr("-25000.75"));
    }

    @Test
    void card_can_open_with_negative_balance() {
        AccountView card = service.createAccount(userId, IdempotencyKey.of("c1"),
                new CreateAccount("Amex", AccountType.CARD, null, Money.inr("-4500.00"), LocalDate.of(2026, 3, 1)))
                .value();

        assertThat(service.getAccount(userId, card.id()).balance()).isEqualTo(Money.inr("-4500.00"));
    }

    @Test
    void retrying_account_creation_returns_the_same_account_and_posts_once() {
        CreateAccount command = new CreateAccount("Cash", AccountType.CASH, null, Money.inr("500"), null);
        IdempotentResult<AccountView> first = service.createAccount(userId, IdempotencyKey.of("same"), command);
        IdempotentResult<AccountView> retry = service.createAccount(userId, IdempotencyKey.of("same"), command);

        assertThat(retry.replayed()).isTrue();
        assertThat(retry.value()).isEqualTo(first.value());
        assertThat(ledger.accountRows.values()).filteredOn(account -> account.getType().isUserFacing()).hasSize(1);
        assertThat(ledger.entryRows).hasSize(2);
        assertThat(service.getAccount(userId, first.value().id()).balance()).isEqualTo(Money.inr("500.00"));
    }

    @Test
    void reusing_an_account_key_for_a_transaction_is_rejected() {
        AccountView account = service.createAccount(userId, IdempotencyKey.of("k"),
                new CreateAccount("Cash", AccountType.CASH, null, null, null)).value();

        assertThatThrownBy(() -> ledger.transactionService.record(userId, IdempotencyKey.of("k"),
                new RecordTransaction(TransactionKind.EXPENSE, account.id(), null, Money.inr("1"),
                        LocalDate.of(2026, 3, 1), null, null, null, null)))
                .isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void list_shows_only_the_users_own_accounts_with_derived_balances() {
        AccountView bank = service.createAccount(userId, IdempotencyKey.of("b"),
                new CreateAccount("Bank", AccountType.BANK, null, Money.inr("10000"), null)).value();
        AccountView wallet = service.createAccount(userId, IdempotencyKey.of("w"),
                new CreateAccount("Paytm", AccountType.WALLET, null, null, null)).value();
        service.createAccount(UUID.randomUUID(), IdempotencyKey.of("b"),
                new CreateAccount("Someone else's", AccountType.BANK, null, Money.inr("999"), null));
        ledger.transactionService.record(userId, IdempotencyKey.of("t"), new RecordTransaction(
                TransactionKind.TRANSFER, bank.id(), wallet.id(), Money.inr("1500.50"), LocalDate.of(2026, 3, 2),
                null, null, null, null));

        // Bank: 10000.00 - 1500.50 = 8499.50; wallet: +1500.50. The EXTERNAL account is hidden.
        assertThat(service.listAccounts(userId))
                .extracting(AccountView::name, AccountView::balance)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Bank", Money.inr("8499.50")),
                        org.assertj.core.groups.Tuple.tuple("Paytm", Money.inr("1500.50")));
    }

    @Test
    void another_users_account_is_not_found() {
        AccountView mine = service.createAccount(userId, IdempotencyKey.of("m"),
                new CreateAccount("Mine", AccountType.BANK, null, null, null)).value();

        assertThatThrownBy(() -> service.getAccount(UUID.randomUUID(), mine.id()))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Account not found.");
    }

    @Test
    void the_external_account_is_never_visible() {
        service.createAccount(userId, IdempotencyKey.of("m"),
                new CreateAccount("Mine", AccountType.BANK, null, Money.inr("1"), null));
        UUID external = ledger.accountRows.values().stream()
                .filter(account -> account.getType() == AccountType.EXTERNAL).findFirst().orElseThrow().getId();

        assertThatThrownBy(() -> service.getAccount(userId, external)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("x"),
                new CreateAccount("Sneaky", AccountType.EXTERNAL, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void validates_name_and_opening_currency() {
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("n"),
                new CreateAccount("   ", AccountType.BANK, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("c"),
                new CreateAccount("USD acct", AccountType.BANK, Currency.getInstance("USD"), Money.inr("1"), null)))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void zero_opening_balance_posts_nothing() {
        service.createAccount(userId, IdempotencyKey.of("z"),
                new CreateAccount("Empty", AccountType.CASH, null, Money.inr("0.00"), null));
        assertThat(ledger.entryRows).isEmpty();
    }
}
