package com.centsible.core.mab;

import com.centsible.core.common.NotFoundException;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Reading and removing an account's MAB requirement, always through the owner-scoped account lookup. */
class MabRequirementServiceTest {

    private static final UUID USER = new UUID(1, 1);
    private static final UUID OTHER_USER = new UUID(1, 2);
    private static final UUID ACCOUNT = new UUID(2, 1);
    private static final Instant NOW = Instant.parse("2026-10-13T04:30:00Z");

    private final AccountMabRequirementRepository requirements = mock(AccountMabRequirementRepository.class);
    private final LedgerReader ledger = mock(LedgerReader.class);
    private final MabService service = new MabService(requirements, ledger, Clock.fixed(NOW, ZoneOffset.UTC));

    private void givenOwnedAccount() {
        when(ledger.requireAccount(USER, ACCOUNT)).thenReturn(new AccountView(ACCOUNT, "Savings", AccountType.BANK,
                Money.INR, Money.inr("0"), NOW, 0));
        when(ledger.requireAccount(OTHER_USER, ACCOUNT)).thenThrow(new NotFoundException("Account"));
    }

    @Test
    void the_requirement_is_returned_with_its_amount_unchanged() {
        givenOwnedAccount();
        AccountMabRequirement requirement = new AccountMabRequirement(ACCOUNT, USER, Money.inr("10000.0"), NOW);
        when(requirements.findByAccountIdAndUserId(ACCOUNT, USER)).thenReturn(Optional.of(requirement));

        MabService.RequirementView view = service.getRequirement(USER, ACCOUNT);

        assertThat(view.accountId()).isEqualTo(ACCOUNT);
        assertThat(view.requiredMab()).isEqualTo(Money.inr("10000.00"));
    }

    @Test
    void no_requirement_is_not_found() {
        givenOwnedAccount();
        when(requirements.findByAccountIdAndUserId(ACCOUNT, USER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getRequirement(USER, ACCOUNT)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void removing_deletes_the_configuration_row_and_is_idempotent() {
        givenOwnedAccount();
        AccountMabRequirement requirement = new AccountMabRequirement(ACCOUNT, USER, Money.inr("5000"), NOW);
        when(requirements.findByAccountIdAndUserId(ACCOUNT, USER)).thenReturn(Optional.of(requirement));

        assertThat(service.removeRequirement(USER, ACCOUNT)).isTrue();
        verify(requirements).delete(requirement);

        when(requirements.findByAccountIdAndUserId(ACCOUNT, USER)).thenReturn(Optional.empty());
        assertThat(service.removeRequirement(USER, ACCOUNT)).isFalse();
    }

    @Test
    void another_users_account_is_not_found_and_nothing_is_read_or_deleted() {
        givenOwnedAccount();
        assertThatThrownBy(() -> service.getRequirement(OTHER_USER, ACCOUNT)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.removeRequirement(OTHER_USER, ACCOUNT))
                .isInstanceOf(NotFoundException.class);
        verify(requirements, never()).findByAccountIdAndUserId(any(), any());
        verify(requirements, never()).delete(any());
    }
}
