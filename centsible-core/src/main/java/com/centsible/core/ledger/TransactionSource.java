package com.centsible.core.ledger;

/** Where a transaction came from. Recorded on every transaction for the audit trail. */
public enum TransactionSource {
    MANUAL,
    CHAT,
    CSV,
    PDF,
    EMAIL,
    RECEIPT,
    AGGREGATOR,
    /** Synthetic demo data loaded by the {@code demo} profile. */
    SEED
}
