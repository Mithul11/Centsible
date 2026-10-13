package com.centsible.core.ledger;

import com.centsible.core.money.Money;

import java.time.Instant;
import java.util.Currency;
import java.util.UUID;

/**
 * A user's account with its balance derived from the ledger.
 *
 * @param balance the derived balance, or {@code null} when the sum of its entries lies outside the
 *                NUMERIC(19,4) range and cannot be represented; check {@link #balanceAvailable()} first
 */
public record AccountView(UUID id, String name, AccountType type, Currency currency, Money balance,
                          Instant createdAt, long version) {

    static AccountView of(Account account, Money balance) {
        return new AccountView(account.getId(), account.getName(), account.getType(), account.getCurrency(),
                balance, account.getCreatedAt(), account.getVersion());
    }

    /** False only when the derived balance is outside the representable range; see {@link #balance()}. */
    public boolean balanceAvailable() {
        return balance != null;
    }
}
