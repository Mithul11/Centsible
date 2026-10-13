package com.centsible.core.ledger;

import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only views of the ledger for budgets, MAB, loans, recurring detection and safe-to-spend. Every method is
 * scoped to {@code userId}; an account of another user is reported as not found.
 */
public interface LedgerReader {

    /**
     * @param openingBalance  the balance at the end of the day before {@code from}
     * @param netChangeByDay  the net of the account's entries per day in {@code [from, to]}; days without entries
     *                        are absent
     */
    record AccountActivity(UUID accountId, Currency currency, Money openingBalance,
                           Map<LocalDate, Money> netChangeByDay) {
    }

    AccountActivity accountActivity(UUID userId, UUID accountId, LocalDate from, LocalDate to);

    /** Live (neither reversed nor a reversal) expenses dated in {@code [from, to]}, oldest first. */
    List<TransactionView> liveExpenses(UUID userId, LocalDate from, LocalDate to);

    /** The user's own accounts (not the EXTERNAL system account) with balances from entries dated on or before {@code asOf}. */
    List<AccountView> accountsAsOf(UUID userId, LocalDate asOf);

    /** Throws {@link com.centsible.core.common.NotFoundException} unless the account is the user's own. */
    AccountView requireAccount(UUID userId, UUID accountId);
}
