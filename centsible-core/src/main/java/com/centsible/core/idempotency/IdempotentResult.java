package com.centsible.core.idempotency;

/**
 * The result of an idempotent write. {@code replayed} is true when the key had already been used and
 * the original result was returned instead of writing again.
 */
public record IdempotentResult<T>(T value, boolean replayed) {
}
