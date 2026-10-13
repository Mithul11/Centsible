package com.centsible.core.ledger;

/**
 * What a transaction does. The postings for each kind (account is the primary account, counter is the
 * transfer destination or the user's {@link AccountType#EXTERNAL} account) are:
 *
 * <pre>
 *   EXPENSE          account -amount, counter +amount
 *   INCOME           account +amount, counter -amount
 *   TRANSFER         account -amount, counter +amount   (counter is the user's own destination account)
 *   OPENING_BALANCE  account +amount, counter -amount   (amount may be negative, e.g. a card's dues)
 * </pre>
 *
 * A reversal keeps the original's kind and posts the negated entries.
 */
public enum TransactionKind {
    EXPENSE,
    INCOME,
    TRANSFER,
    OPENING_BALANCE;

    /** Kinds a user may record directly; opening balances come only from account creation. */
    public boolean isUserRecordable() {
        return this != OPENING_BALANCE;
    }

    /** Whether the amount may be split by category. */
    public boolean allowsSplits() {
        return this == EXPENSE || this == INCOME;
    }
}
