package com.centsible.core.idempotency;

import com.centsible.core.common.DomainValidationException;

import java.util.Objects;

/**
 * A client-chosen key that makes a money-moving write safe to retry. Keys are scoped per user and
 * are 1 to 255 visible ASCII characters (a UUID is typical).
 */
public record IdempotencyKey(String value) {

    public static final int MAX_LENGTH = 255;

    public IdempotencyKey {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty() || value.length() > MAX_LENGTH) {
            throw new DomainValidationException("Idempotency-Key must be 1 to " + MAX_LENGTH + " characters.");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                throw new DomainValidationException("Idempotency-Key must contain only visible ASCII characters.");
            }
        }
    }

    public static IdempotencyKey of(String value) {
        return new IdempotencyKey(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
