package com.centsible.core.idempotency;

/** The key was already used for a different request (another operation or different content). */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException() {
        super("This Idempotency-Key was already used for a different request.");
    }
}
