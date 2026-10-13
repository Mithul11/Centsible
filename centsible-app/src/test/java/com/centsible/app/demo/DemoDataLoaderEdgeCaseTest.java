package com.centsible.app.demo;

import com.centsible.app.auth.AuthService;
import com.centsible.app.auth.UserAccount;
import com.centsible.app.auth.UserAccountRepository;
import com.centsible.core.categorization.CategoryRuleService;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.seed.DemoDataGenerator;
import com.centsible.core.seed.DemoDataGenerator.DemoDataset;
import com.centsible.core.seed.DemoDataGenerator.DemoTransaction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Refusal conditions at their boundaries, idempotent re-runs, and honouring the configured seed and end month. */
class DemoDataLoaderEdgeCaseTest {

    private static final String PASSWORD = "demo-only-passphrase";
    private static final String EMAIL = "demo@centsible.test";
    private static final UUID USER = UUID.randomUUID();
    private static final UUID ACCOUNT = UUID.randomUUID();

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final AuthService authService = mock(AuthService.class);
    private final AccountService accounts = mock(AccountService.class);
    private final TransactionService transactions = mock(TransactionService.class);
    private final CategoryRuleService rules = mock(CategoryRuleService.class);

    // ---------------------------------------------------------------- refusals

    @Test
    void refuses_when_the_demo_profile_is_active_but_the_flag_is_off() {
        DemoProperties disabled = new DemoProperties(false, EMAIL, PASSWORD, null, null);

        assertThatThrownBy(() -> run(env("demo"), disabled)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(users, authService, accounts, transactions, rules);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PROD", "Production", "prod"})
    void refuses_alongside_any_spelling_of_a_production_profile(String profile) {
        assertThatThrownBy(() -> run(env(profile, "demo"), props(EMAIL, PASSWORD, null, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("never in prod");
        verifyNoInteractions(users, authService, accounts, transactions, rules);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"demo@centsible.test.example.com", "demo@centsible.testing", "demo@centsible"})
    void refuses_emails_outside_the_reserved_test_domain(String email) {
        assertThatThrownBy(() -> run(env("demo"), props(email, PASSWORD, null, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(".test");
        verifyNoInteractions(users, authService, accounts, transactions, rules);
    }

    @Test
    void refuses_a_missing_email_or_password() {
        assertThatThrownBy(() -> run(env("demo"), props(null, PASSWORD, null, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> run(env("demo"), props(EMAIL, null, null, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("CENTSIBLE_DEMO_PASSWORD");
        verifyNoInteractions(users, authService, accounts, transactions, rules);
    }

    @Test
    void the_password_length_boundary_is_exact() {
        String eleven = "p".repeat(DemoDataLoader.MIN_PASSWORD_LENGTH - 1);
        String twelve = "p".repeat(DemoDataLoader.MIN_PASSWORD_LENGTH);
        givenExistingUserAndReplays();

        assertThatThrownBy(() -> run(env("demo"), props(EMAIL, eleven, null, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining(eleven);
        assertThatCode(() -> run(env("demo"), props(EMAIL, twelve, null, null))).doesNotThrowAnyException();
    }

    @Test
    void the_properties_never_print_the_password() {
        assertThat(props(EMAIL, PASSWORD, 7L, "2026-09").toString()).doesNotContain(PASSWORD).contains("<redacted>");
    }

    // ---------------------------------------------------------------- idempotent re-runs

    @Test
    void two_runs_use_identical_keys_so_the_second_only_replays() {
        givenExistingUserAndReplays();
        DemoProperties properties = props("DEMO@Centsible.TEST", PASSWORD, null, "2026-09");

        run(env("demo"), properties);
        run(env("demo"), properties);

        int rows = DemoDataGenerator.generate().transactions().size();
        ArgumentCaptor<IdempotencyKey> keys = ArgumentCaptor.forClass(IdempotencyKey.class);
        verify(transactions, times(2 * rows)).record(eq(USER), keys.capture(), any(), any());
        List<IdempotencyKey> all = keys.getAllValues();
        assertThat(all.subList(rows, 2 * rows)).isEqualTo(all.subList(0, rows));
        verify(accounts, times(2)).createAccount(eq(USER), eq(IdempotencyKey.of("demo-account-savings")), any());
        verify(users, times(2)).findByEmail("demo@centsible.test");
        verifyNoInteractions(authService);
    }

    // ---------------------------------------------------------------- configuration

    @Test
    void the_configured_seed_and_end_month_drive_exactly_the_generated_rows() {
        givenExistingUserAndReplays();
        DemoDataset expected = DemoDataGenerator.generate(7L, YearMonth.of(2027, 2));

        run(env("demo"), props(EMAIL, PASSWORD, 7L, " 2027-02 "));

        ArgumentCaptor<IdempotencyKey> keys = ArgumentCaptor.forClass(IdempotencyKey.class);
        ArgumentCaptor<RecordTransaction> commands = ArgumentCaptor.forClass(RecordTransaction.class);
        verify(transactions, times(expected.transactions().size()))
                .record(eq(USER), keys.capture(), commands.capture(), any());
        assertThat(keys.getAllValues()).extracting(IdempotencyKey::value).containsExactlyElementsOf(
                expected.transactions().stream().map(row -> "demo-txn-" + row.reference()).toList());
        for (int i = 0; i < expected.transactions().size(); i++) {
            DemoTransaction row = expected.transactions().get(i);
            RecordTransaction command = commands.getAllValues().get(i);
            assertThat(command.amount().toBigDecimal()).isEqualByComparingTo(row.amount().toBigDecimal());
            assertThat(command.date()).isEqualTo(row.date());
            assertThat(command.kind()).isEqualTo(row.direction().toKind());
            assertThat(command.accountId()).isEqualTo(ACCOUNT);
        }
    }

    @Test
    void a_blank_end_month_falls_back_to_the_default() {
        givenExistingUserAndReplays();

        run(env("demo"), props(EMAIL, PASSWORD, null, "  "));

        verify(transactions, times(DemoDataGenerator.generate().transactions().size()))
                .record(eq(USER), any(), any(), any());
    }

    // ---------------------------------------------------------------- helpers

    private void givenExistingUserAndReplays() {
        reset(users, accounts, transactions);
        when(users.findByEmail(EMAIL)).thenReturn(Optional.of(new UserAccount(USER, EMAIL, "{noop}x", Instant.EPOCH)));
        when(accounts.createAccount(eq(USER), any(), any())).thenReturn(new IdempotentResult<>(new AccountView(ACCOUNT,
                "Aster Demo Savings", AccountType.BANK, Money.INR, Money.zeroInr(), Instant.EPOCH, 0), true));
        when(transactions.record(eq(USER), any(), any(), any()))
                .thenReturn(new IdempotentResult<>(mock(TransactionView.class), true));
    }

    private void run(MockEnvironment environment, DemoProperties properties) {
        new DemoDataLoader(properties, environment, users, authService, accounts, transactions, rules)
                .run(new DefaultApplicationArguments());
    }

    private static MockEnvironment env(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    private static DemoProperties props(String email, String password, Long seed, String endMonth) {
        return new DemoProperties(true, email, password, seed, endMonth);
    }
}
