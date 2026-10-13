package com.centsible.core.idempotency;

/** The kinds of write an idempotency key can be used for. A key belongs to exactly one operation. */
public enum IdempotentOperation {
    CREATE_ACCOUNT,
    RECORD_TRANSACTION,
    REVERSE_TRANSACTION
}
