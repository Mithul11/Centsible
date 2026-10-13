package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.ledger.LedgerCommands.CreateAccount;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.money.InvalidAmountException;
import com.centsible.core.money.Money;
import com.centsible.core.money.MoneyOutOfRangeException;
import com.centsible.core.money.SupportedCurrencies;
import com.centsible.core.money.UnsupportedCurrencyException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Guards against unsupported currencies and balances that leave the NUMERIC(19,4) range: writes that would
 * overflow are rejected before anything is stored, and reads cope with sums that are already out of range.
 */
class LedgerRangeAndCurrencyGuardTest {

    private static final LocalDate MARCH_10 = LocalDate.of(2026, 3, 10);
    private static final String MAX = "999999999999999.9999";

    private InMemoryLedger ledger;
    private TransactionService transactions;
    private AccountService accounts;
    private final UUID userId = UUID.randomUUID();
    private Account bank;
    private Account wallet;

    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        transactions = ledger.transactionService;
        accounts = ledger.accountService;
        bank = ledger.givenAccount(userId, AccountType.BANK);
        wallet = ledger.givenAccount(userId, AccountType.WALLET);
    }

    @Nested
    class Currencies {

        @ParameterizedTest
        @ValueSource(strings = {"XAU", "XXX", "XDR", "XAG"})
        void money_rejects_currencies_without_a_minor_unit_with_a_domain_exception(String code) {
            Currency currency = Currency.getInstance(code);

            assertThatThrownBy(() -> Money.of("1", currency)).isInstanceOf(UnsupportedCurrencyException.class)
                    .hasMessage("Unsupported currency: " + code + ".");
            assertThatThrownBy(() -> Money.of(BigDecimal.ONE, currency, RoundingMode.HALF_EVEN))
                    .isInstanceOf(UnsupportedCurrencyException.class);
            assertThatThrownBy(() -> Money.zero(currency)).isInstanceOf(UnsupportedCurrencyException.class);
            assertThatThrownBy(() -> Money.ofMinor(1, currency)).isInstanceOf(UnsupportedCurrencyException.class);
        }

        @Test
        void supported_currencies_are_inr_and_usd() {
            assertThat(SupportedCurrencies.codes()).isEqualTo("INR, USD");
            assertThat(SupportedCurrencies.isSupported(Money.INR)).isTrue();
            assertThat(SupportedCurrencies.isSupported(Currency.getInstance("JPY"))).isFalse();
            assertThat(SupportedCurrencies.isSupported(null)).isFalse();
        }

        @Test
        void a_valid_but_unsupported_currency_is_rejected_before_anything_is_stored() {
            assertThatThrownBy(() -> accounts.createAccount(userId, IdempotencyKey.of("jpy"),
                    new CreateAccount("Yen", AccountType.CASH, Currency.getInstance("JPY"), null, null)))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("Unsupported currency: JPY. Supported: INR, USD.");
            assertThat(ledger.accountRows).containsOnlyKeys(bank.getId(), wallet.getId());
            assertThat(ledger.idempotencyRows).isEmpty();
        }
    }

    @Nested
    class MoneyRange {

        @Test
        void fits_accepts_exactly_the_numeric_19_4_range() {
            assertThat(Money.fits(new BigDecimal(MAX))).isTrue();
            assertThat(Money.fits(new BigDecimal("-" + MAX))).isTrue();
            assertThat(Money.fits(new BigDecimal("1000000000000000"))).isFalse();
            assertThat(Money.fits(new BigDecimal("-1000000000000000.0000"))).isFalse();
            // Scale differences do not matter, extra non-zero decimals do.
            assertThat(Money.fits(new BigDecimal("10.000000"))).isTrue();
            assertThat(Money.fits(new BigDecimal("10.00001"))).isFalse();
            assertThat(Money.fits(new BigDecimal("1E+3"))).isTrue();
            assertThat(Money.fits(null)).isFalse();
        }

        @Test
        void overflow_and_malformed_input_raise_domain_exceptions_of_the_original_types() {
            assertThatThrownBy(() -> Money.inr(MAX).plus(Money.inr("0.0001")))
                    .isInstanceOf(MoneyOutOfRangeException.class).isInstanceOf(ArithmeticException.class);
            assertThatThrownBy(() -> Money.inr("1").dividedBy(0, RoundingMode.HALF_EVEN))
                    .isInstanceOf(MoneyOutOfRangeException.class);
            assertThatThrownBy(() -> Money.inr("1.00001"))
                    .isInstanceOf(InvalidAmountException.class).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.inr("abc")).isInstanceOf(InvalidAmountException.class);
        }
    }

    @Nested
    class ProjectedBalances {

        @Test
        void a_transfer_that_would_overflow_the_receiving_account_is_rejected_and_nothing_is_stored() {
            transactions.record(userId, IdempotencyKey.of("in"), income(wallet, MAX));
            int entriesBefore = ledger.entryRows.size();

            // wallet: 999999999999999.9999 + 0.0001 = 10^15, outside NUMERIC(19,4).
            assertThatThrownBy(() -> transactions.record(userId, IdempotencyKey.of("t"),
                    transfer(bank, wallet, "0.0001")))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("This transaction would take an account balance beyond the supported range.");
            assertThat(ledger.entryRows).hasSize(entriesBefore);
            assertThat(balance(wallet)).isEqualTo(Money.inr(MAX));
            assertThat(balance(bank)).isEqualTo(Money.zeroInr());
        }

        @Test
        void a_negative_overflow_of_the_paying_account_is_rejected() {
            transactions.record(userId, IdempotencyKey.of("out"), expense(bank, MAX));

            assertThatThrownBy(() -> transactions.record(userId, IdempotencyKey.of("more"), expense(bank, "0.0001")))
                    .isInstanceOf(DomainValidationException.class);
            assertThat(balance(bank)).isEqualTo(Money.inr("-" + MAX));
        }

        @Test
        void a_write_that_brings_a_balance_back_into_range_is_allowed() {
            transactions.record(userId, IdempotencyKey.of("in"), income(bank, MAX));

            // 999999999999999.9999 - 0.9999 = 999999999999999.0000
            transactions.record(userId, IdempotencyKey.of("out"), expense(bank, "0.9999"));

            assertThat(balance(bank)).isEqualTo(Money.inr("999999999999999"));
        }

        @Test
        void the_external_counterpart_is_checked_too() {
            // Each opening balance credits its account and debits the user's single EXTERNAL INR account:
            // after the first, EXTERNAL = -999999999999999.9999; a second would make it -1999999999999999.9998.
            accounts.createAccount(userId, IdempotencyKey.of("a"),
                    new CreateAccount("A", AccountType.BANK, null, Money.inr(MAX), MARCH_10));
            int accountsBefore = ledger.accountRows.size();

            assertThatThrownBy(() -> accounts.createAccount(userId, IdempotencyKey.of("b"),
                    new CreateAccount("B", AccountType.BANK, null, Money.inr(MAX), MARCH_10)))
                    .isInstanceOf(DomainValidationException.class);
            assertThat(ledger.accountRows).hasSize(accountsBefore);
        }

        @Test
        void a_sum_already_out_of_range_is_reported_as_unavailable_instead_of_failing_reads() {
            // Two entries of 999999999999999.9999 each, e.g. from concurrent writes that both passed the check:
            // the sum 1999999999999999.9998 does not fit NUMERIC(19,4).
            givenEntry(bank, MAX);
            givenEntry(bank, MAX);

            AccountView view = accounts.getAccount(userId, bank.getId());
            assertThat(view.balanceAvailable()).isFalse();
            assertThat(view.balance()).isNull();
            assertThat(accounts.getAccountAsOf(userId, bank.getId(), MARCH_10).balanceAvailable()).isFalse();
            assertThat(accounts.listAccounts(userId))
                    .extracting(AccountView::id, AccountView::balanceAvailable)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple(bank.getId(), false),
                            org.assertj.core.groups.Tuple.tuple(wallet.getId(), true));
        }
    }

    @Nested
    class Splits {

        @Test
        void splits_whose_total_exceeds_the_money_range_fail_validation_not_arithmetic() {
            // 999999999999999.9999 + 1 = 1000000000000000.9999: past 10^15, so Money could not hold the total.
            assertThatThrownBy(() -> TransactionLabels.splits(TransactionKind.EXPENSE, Money.inr(MAX), List.of(
                    new SplitLine(Money.inr(MAX), "a", null), new SplitLine(Money.inr("1"), "b", null))))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessage("Splits sum to 1000000000000000.9999 but the transaction amount is "
                            + "999999999999999.9999.");
        }

        @Test
        void splits_that_sum_exactly_to_the_largest_amount_are_accepted() {
            // 600000000000000 + 399999999999999.9999 = 999999999999999.9999
            assertThat(TransactionLabels.splits(TransactionKind.INCOME, Money.inr(MAX), List.of(
                    new SplitLine(Money.inr("600000000000000"), "a", null),
                    new SplitLine(Money.inr("399999999999999.9999"), "b", null)))).hasSize(2);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void givenEntry(Account account, String amount) {
        LedgerEntry entry = new LedgerEntry(UUID.randomUUID(), userId, UUID.randomUUID(),
                new Posting(account.getId(), Money.inr(amount)), MARCH_10, InMemoryLedger.NOW);
        ledger.entryRows.put(entry.getId(), entry);
    }

    private Money balance(Account account) {
        return accounts.getAccount(userId, account.getId()).balance();
    }

    private static RecordTransaction income(Account account, String amount) {
        return new RecordTransaction(TransactionKind.INCOME, account.getId(), null, Money.inr(amount), MARCH_10,
                "Test", null, null, null);
    }

    private static RecordTransaction expense(Account account, String amount) {
        return new RecordTransaction(TransactionKind.EXPENSE, account.getId(), null, Money.inr(amount), MARCH_10,
                "Test", null, null, null);
    }

    private static RecordTransaction transfer(Account from, Account to, String amount) {
        return new RecordTransaction(TransactionKind.TRANSFER, from.getId(), to.getId(), Money.inr(amount), MARCH_10,
                null, null, null, null);
    }
}
