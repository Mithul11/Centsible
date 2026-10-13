package com.centsible.core.ledger;

import com.centsible.core.money.Money;

import java.util.Objects;
import java.util.UUID;

/**
 * One signed leg of a transaction against one account, before it is persisted as a {@link LedgerEntry}.
 * Positive amounts increase the account's balance; negative amounts decrease it.
 */
public record Posting(UUID accountId, Money amount) {

    public Posting {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(amount, "amount");
        if (amount.isZero()) {
            throw new IllegalArgumentException("A posting must not be zero.");
        }
    }

    public Posting reversed() {
        return new Posting(accountId, amount.negate());
    }
}
