package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotencyKeyReusedException;
import com.centsible.core.ledger.LedgerCommands.CreateAccount;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Edge cases for {@link AccountService} beyond {@link AccountServiceTest}. */
class AccountServiceEdgeCaseTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final LocalDate MARCH_1 = LocalDate.of(2026, 3, 1);

    private InMemoryLedger ledger;
    private AccountService service;
    private final UUID userId = UUID.randomUUID();
    private final UUID otherUserId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        service = ledger.accountService;
    }

    /**
     * BUG: currencies without a minor unit in ISO 4217 (XAU gold, XXX "no currency", XDR) have
     * {@code getDefaultFractionDigits() == -1}. The API accepts any known three-letter code, so the account is
     * created and committed, but every later {@code Money.toPlainString()} on its balance throws
     * {@code IllegalArgumentException("Unsupported currency")}. In the app that is a 500 on the create response
     * and on every subsequent GET /api/accounts for that user.
     */
    @Test
    void an_account_in_a_currency_without_minor_units_is_rejected_and_nothing_is_stored() {
        Currency gold = Currency.getInstance("XAU");

        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("gold"),
                new CreateAccount("Gold", AccountType.WALLET, gold, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThat(ledger.accountRows).isEmpty();
    }

    @Test
    void balance_as_of_is_inclusive_of_the_day_and_zero_before_the_first_entry() {
        AccountView bank = service.createAccount(userId, IdempotencyKey.of("b"),
                new CreateAccount("Bank", AccountType.BANK, null, Money.inr("2500.50"), MARCH_1)).value();

        assertThat(service.getAccountAsOf(userId, bank.id(), MARCH_1.minusDays(1)).balance()).isEqualTo(Money.zeroInr());
        assertThat(service.getAccountAsOf(userId, bank.id(), MARCH_1).balance()).isEqualTo(Money.inr("2500.50"));
    }

    @Test
    void another_users_balance_as_of_is_not_found() {
        AccountView bank = service.createAccount(userId, IdempotencyKey.of("b"),
                new CreateAccount("Bank", AccountType.BANK, null, Money.inr("100"), MARCH_1)).value();

        assertThatThrownBy(() -> service.getAccountAsOf(otherUserId, bank.id(), MARCH_1))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Account not found.");
    }

    @Test
    void the_external_account_balance_cannot_be_read_by_id_even_as_of_a_date() {
        service.createAccount(userId, IdempotencyKey.of("b"),
                new CreateAccount("Bank", AccountType.BANK, null, Money.inr("100"), MARCH_1));
        UUID external = ledger.accountRows.values().stream()
                .filter(account -> account.getType() == AccountType.EXTERNAL).findFirst().orElseThrow().getId();

        assertThatThrownBy(() -> service.getAccountAsOf(userId, external, MARCH_1)).isInstanceOf(NotFoundException.class);
        assertThat(service.listAccounts(userId)).extracting(AccountView::id).doesNotContain(external);
    }

    @Test
    void opening_balance_retry_with_another_scale_replays_but_another_date_or_amount_is_rejected() {
        service.createAccount(userId, IdempotencyKey.of("k"),
                new CreateAccount("Cash", AccountType.CASH, null, Money.inr("500"), MARCH_1));

        assertThat(service.createAccount(userId, IdempotencyKey.of("k"),
                new CreateAccount(" Cash ", AccountType.CASH, Money.INR, Money.inr("500.0000"), MARCH_1)).replayed())
                .isTrue();
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("k"),
                new CreateAccount("Cash", AccountType.CASH, null, Money.inr("500"), MARCH_1.plusDays(1))))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("k"),
                new CreateAccount("Cash", AccountType.CASH, null, Money.inr("500.01"), MARCH_1)))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(ledger.entryRows).hasSize(2);
    }

    @Test
    void the_same_account_key_used_by_two_users_creates_two_accounts() {
        CreateAccount command = new CreateAccount("Cash", AccountType.CASH, null, Money.inr("10"), MARCH_1);
        AccountView mine = service.createAccount(userId, IdempotencyKey.of("same"), command).value();
        AccountView theirs = service.createAccount(otherUserId, IdempotencyKey.of("same"), command).value();

        assertThat(theirs.id()).isNotEqualTo(mine.id());
        assertThat(service.listAccounts(userId)).extracting(AccountView::id).containsExactly(mine.id());
        assertThat(service.listAccounts(otherUserId)).extracting(AccountView::id).containsExactly(theirs.id());
    }

    @Test
    void a_usd_account_gets_its_own_usd_external_counterpart() {
        AccountView usd = service.createAccount(userId, IdempotencyKey.of("usd"),
                new CreateAccount("Travel card", AccountType.CARD, USD, Money.of("250.75", USD), MARCH_1)).value();

        assertThat(service.getAccount(userId, usd.id()).balance()).isEqualTo(Money.of("250.75", USD));
        assertThat(ledger.accountRows.values())
                .filteredOn(account -> account.getType() == AccountType.EXTERNAL)
                .extracting(Account::getCurrency)
                .containsExactly(USD);
    }

    @Test
    void the_smallest_negative_opening_balance_is_posted_exactly() {
        AccountView card = service.createAccount(userId, IdempotencyKey.of("c"),
                new CreateAccount("Card", AccountType.CARD, null, Money.inr("-0.0001"), MARCH_1)).value();

        assertThat(service.getAccount(userId, card.id()).balance().toBigDecimal()).hasToString("-0.0001");
    }

    @Test
    void name_length_is_checked_after_trimming() {
        String hundred = "n".repeat(AccountService.MAX_NAME_LENGTH);

        assertThat(service.createAccount(userId, IdempotencyKey.of("a"),
                new CreateAccount("  " + hundred + "  ", AccountType.BANK, null, null, null)).value().name())
                .isEqualTo(hundred);
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("b"),
                new CreateAccount(hundred + "n", AccountType.BANK, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("c"),
                new CreateAccount(null, AccountType.BANK, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> service.createAccount(userId, IdempotencyKey.of("d"),
                new CreateAccount("Bank", null, null, null, null)))
                .isInstanceOf(DomainValidationException.class);
    }
}
