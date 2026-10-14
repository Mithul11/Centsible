package com.centsible.core.safespend;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AffordabilityTest {

    private final SafeToSpendCalculator.Result before = SafeToSpendCalculator.compute(LocalDate.of(2026, 10, 14),
            new SafeToSpendCalculator.Inputs(Money.inr("60000"), Money.inr("15000"), Money.inr("10000"),
                    Money.inr("5000"), Money.inr("3000")));

    @Test
    void payment_reduces_spendable_and_per_day_exactly() {
        Affordability a = Affordability.of(before, Money.inr("24999.50"));
        assertThat(a.before().spendableThisMonth()).isEqualTo(Money.inr("27000"));
        assertThat(a.after().spendableThisMonth()).isEqualTo(Money.inr("2000.50"));
        assertThat(a.after().perDay()).isEqualTo(Money.inr("111.1389"));
        assertThat(a.affordable()).isTrue();

        Affordability tooMuch = Affordability.of(before, Money.inr("27000.01"));
        assertThat(tooMuch.after().spendableThisMonth()).isEqualTo(Money.inr("-0.01"));
        assertThat(tooMuch.affordable()).isFalse();
        assertThat(tooMuch.after().status()).isEqualTo(SafeToSpendCalculator.Status.SHORTFALL);

        assertThat(Affordability.of(before, Money.inr("27000")).affordable()).isTrue();
        assertThatThrownBy(() -> Affordability.of(before, Money.zeroInr())).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void audit_entries_accept_key_value_tokens_only() {
        UUID user = UUID.randomUUID();
        new ToolAuditLog.Entry(user, "planner", "get_balance", ToolAuditOutcome.OK,
                "accountId=" + user + " from=2026-01-01 limit=20 category=set");
        for (String bad : new String[] {"title=Buy a car", "email=a@b.com", "note=\"hi\"", "x".repeat(501)}) {
            assertThatThrownBy(() -> new ToolAuditLog.Entry(user, "planner", "get_balance", ToolAuditOutcome.OK, bad))
                    .isInstanceOf(DomainValidationException.class);
        }
        assertThatThrownBy(() -> new ToolAuditLog.Entry(user, "Planner Bot", "get_balance", ToolAuditOutcome.OK, ""))
                .isInstanceOf(DomainValidationException.class);
    }
}
