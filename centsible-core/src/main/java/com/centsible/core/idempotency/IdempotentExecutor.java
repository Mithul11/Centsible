package com.centsible.core.idempotency;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * Runs a money-moving write at most once per {@code (user, idempotency key)}.
 *
 * <ol>
 *   <li>If the key is already recorded for this user, the original resource is loaded and returned
 *       ({@code replayed = true}). The same key with a different operation or different request content
 *       is rejected with {@link IdempotencyKeyReusedException}.</li>
 *   <li>Otherwise the key is claimed by inserting an {@link IdempotencyRecord} and flushing it
 *       <em>before</em> the write, in the same database transaction. A concurrent request with the same
 *       key blocks on the unique index and then fails; that failure is turned into a lookup that returns
 *       the first request's result.</li>
 * </ol>
 *
 * The result of a fresh write is read back with the same loader as a replay, after commit, so the first
 * response and every retry are identical: they both show exactly what was stored.
 */
@Component
public class IdempotentExecutor {

    private final IdempotencyRecordRepository records;
    private final TransactionOperations transactions;
    private final Clock clock;

    public IdempotentExecutor(IdempotencyRecordRepository records, TransactionOperations transactions, Clock clock) {
        this.records = records;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * @param write  performs the write, creating the resource with the given pre-assigned ID
     * @param loader loads the stored result: {@code (userId, resourceId) -> result}, scoped to the user
     */
    public <T> IdempotentResult<T> execute(UUID userId, IdempotencyKey key, IdempotentOperation operation,
                                           String requestFingerprint, Consumer<UUID> write,
                                           BiFunction<UUID, UUID, T> loader) {
        Claim claim;
        try {
            claim = transactions.execute(status -> {
                Optional<IdempotencyRecord> existing = recordFor(userId, key, operation, requestFingerprint);
                if (existing.isPresent()) {
                    return new Claim(existing.get().getResourceId(), true);
                }
                UUID resourceId = UUID.randomUUID();
                records.saveAndFlush(new IdempotencyRecord(UUID.randomUUID(), userId, key, operation,
                        requestFingerprint, resourceId, clock.instant()));
                write.accept(resourceId);
                return new Claim(resourceId, false);
            });
        } catch (DataIntegrityViolationException raced) {
            // Usually a concurrent request claimed the same key first. If no record exists, the failure
            // was something else and is rethrown unchanged.
            claim = transactions.execute(status -> recordFor(userId, key, operation, requestFingerprint)
                    .map(existing -> new Claim(existing.getResourceId(), true))
                    .orElseThrow(() -> raced));
        }
        UUID resourceId = claim.resourceId();
        return new IdempotentResult<>(transactions.execute(status -> loader.apply(userId, resourceId)),
                claim.replayed());
    }

    private Optional<IdempotencyRecord> recordFor(UUID userId, IdempotencyKey key, IdempotentOperation operation,
                                                  String requestFingerprint) {
        Optional<IdempotencyRecord> existing = records.findByUserIdAndIdempotencyKey(userId, key.value());
        if (existing.isPresent() && !existing.get().matches(operation, requestFingerprint)) {
            throw new IdempotencyKeyReusedException();
        }
        return existing;
    }

    private record Claim(UUID resourceId, boolean replayed) {
    }
}
