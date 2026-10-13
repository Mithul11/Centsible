package com.centsible.core.importing;

import com.centsible.core.ledger.TransactionKind;

/** Money leaving (DEBIT) or arriving in (CREDIT) the account the row belongs to. */
public enum TransactionDirection {
    DEBIT,
    CREDIT;

    /** Imported rows are recorded as expenses or income against the user's EXTERNAL account. */
    public TransactionKind toKind() {
        return this == DEBIT ? TransactionKind.EXPENSE : TransactionKind.INCOME;
    }
}
