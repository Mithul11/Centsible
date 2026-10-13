package com.centsible.core.ledger;

/**
 * What kind of account a user holds. {@link #EXTERNAL} is a system account, one per user and currency,
 * that stands for "the outside world": it is the other side of every income, expense and opening
 * balance so that every transaction's entries sum to zero. Users never create or see it.
 */
public enum AccountType {
    BANK,
    CARD,
    CASH,
    WALLET,
    EXTERNAL;

    public boolean isUserFacing() {
        return this != EXTERNAL;
    }
}
