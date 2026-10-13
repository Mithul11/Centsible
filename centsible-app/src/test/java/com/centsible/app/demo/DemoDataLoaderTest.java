package com.centsible.app.demo;

import com.centsible.app.auth.AuthService;
import com.centsible.app.auth.UserAccount;
import com.centsible.app.auth.UserAccountRepository;
import com.centsible.core.categorization.CategoryRuleService;
import com.centsible.core.common.ConflictException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerCommands.Origin;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.money.Money;
import com.centsible.core.seed.DemoDataGenerator;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DemoDataLoaderTest {

    private static final String PASSWORD = "demo-only-passphrase";
    private static final UUID USER = UUID.randomUUID();
    private static final UUID ACCOUNT = UUID.randomUUID();

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final AuthService authService = mock(AuthService.class);
    private final AccountService accounts = mock(AccountService.class);
    private final TransactionService transactions = mock(TransactionService.class);
    private final CategoryRuleService rules = mock(CategoryRuleService.class);

    @Test
    void refuses_to_run_without_the_demo_profile_or_with_prod() {
        assertThatThrownBy(() -> loader(env(), props(PASSWORD)).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> loader(env("demo", "prod"), props(PASSWORD)).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("never in prod");
        verifyNoInteractions(users, authService, accounts, transactions, rules);
    }

    @Test
    void refuses_to_run_without_a_password_or_with_a_real_looking_email() {
        assertThatThrownBy(() -> loader(env("demo"), props("")).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("CENTSIBLE_DEMO_PASSWORD")
                .hasMessageNotContaining(PASSWORD);
        DemoProperties realEmail = new DemoProperties(true, "someone@gmail.com", PASSWORD, null, null);
        assertThatThrownBy(() -> loader(env("demo"), realEmail).run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(".test");
        verifyNoInteractions(users, authService, accounts, transactions);
    }

    @Test
    void loads_every_generated_row_with_a_fixed_key_and_seed_source() {
        when(users.findByEmail("demo@centsible.test")).thenReturn(Optional.empty());
        when(authService.signup("demo@centsible.test", PASSWORD))
                .thenReturn(new UserAccount(USER, "demo@centsible.test", "{noop}hash", Instant.EPOCH));
        when(accounts.createAccount(eq(USER), eq(IdempotencyKey.of("demo-account-savings")), any()))
                .thenReturn(new IdempotentResult<>(new AccountView(ACCOUNT, "Aster Demo Savings", AccountType.BANK,
                        Money.INR, Money.zeroInr(), Instant.EPOCH, 0), false));
        when(rules.create(eq(USER), any())).thenThrow(new ConflictException("exists"));
        when(transactions.record(eq(USER), any(), any(), any()))
                .thenReturn(new IdempotentResult<>(mock(TransactionView.class), true));

        loader(env("demo"), props(PASSWORD)).run(new DefaultApplicationArguments());

        int expected = DemoDataGenerator.generate().transactions().size();
        ArgumentCaptor<IdempotencyKey> keys = ArgumentCaptor.forClass(IdempotencyKey.class);
        ArgumentCaptor<Origin> origins = ArgumentCaptor.forClass(Origin.class);
        verify(transactions, times(expected)).record(eq(USER), keys.capture(), any(), origins.capture());
        assertThat(keys.getAllValues()).extracting(IdempotencyKey::value).allMatch(k -> k.startsWith("demo-txn-SEED"))
                .doesNotHaveDuplicates();
        assertThat(origins.getAllValues()).extracting(Origin::source).containsOnly(TransactionSource.SEED);
    }

    @Test
    void an_existing_demo_user_is_reused_not_recreated() {
        when(users.findByEmail("demo@centsible.test"))
                .thenReturn(Optional.of(new UserAccount(USER, "demo@centsible.test", "{noop}x", Instant.EPOCH)));
        when(accounts.createAccount(eq(USER), any(), any()))
                .thenReturn(new IdempotentResult<>(new AccountView(ACCOUNT, "Aster Demo Savings", AccountType.BANK,
                        Money.INR, Money.zeroInr(), Instant.EPOCH, 0), true));
        when(transactions.record(eq(USER), any(), any(), any()))
                .thenReturn(new IdempotentResult<>(mock(TransactionView.class), true));

        loader(env("demo"), props(PASSWORD)).run(new DefaultApplicationArguments());

        verify(authService, never()).signup(any(), any());
    }

    private DemoDataLoader loader(MockEnvironment environment, DemoProperties properties) {
        return new DemoDataLoader(properties, environment, users, authService, accounts, transactions, rules);
    }

    private static MockEnvironment env(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    private static DemoProperties props(String password) {
        return new DemoProperties(true, "demo@centsible.test", password, null, "2026-09");
    }
}
