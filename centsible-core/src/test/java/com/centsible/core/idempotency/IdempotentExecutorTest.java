package com.centsible.core.idempotency;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdempotentExecutorTest {

    private final IdempotencyRecordRepository records = mock(IdempotencyRecordRepository.class);
    private final IdempotentExecutor executor = new IdempotentExecutor(records, TransactionOperations.withoutTransaction(),
            Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
    private final UUID userId = UUID.randomUUID();
    private final IdempotencyKey key = IdempotencyKey.of("key-1");
    private final AtomicInteger writes = new AtomicInteger();

    @Test
    void first_call_claims_the_key_writes_once_and_returns_the_stored_result() {
        when(records.findByUserIdAndIdempotencyKey(userId, "key-1")).thenReturn(Optional.empty());
        AtomicReference<UUID> written = new AtomicReference<>();

        IdempotentResult<String> result = executor.execute(userId, key, IdempotentOperation.RECORD_TRANSACTION, "fp",
                resourceId -> {
                    writes.incrementAndGet();
                    written.set(resourceId);
                }, (user, id) -> "loaded " + id);

        assertThat(writes).hasValue(1);
        // The response is read back exactly as a replay would read it.
        assertThat(result).isEqualTo(new IdempotentResult<>("loaded " + written.get(), false));
        ArgumentCaptor<IdempotencyRecord> claimed = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(records).saveAndFlush(claimed.capture());
        assertThat(claimed.getValue().getResourceId()).isEqualTo(written.get());
        assertThat(claimed.getValue().getIdempotencyKey()).isEqualTo("key-1");
    }

    @Test
    void known_key_with_same_request_replays_without_writing() {
        UUID resourceId = UUID.randomUUID();
        when(records.findByUserIdAndIdempotencyKey(userId, "key-1")).thenReturn(Optional.of(record("fp", resourceId)));

        IdempotentResult<String> result = executor.execute(userId, key, IdempotentOperation.RECORD_TRANSACTION, "fp",
                id -> writes.incrementAndGet(), (user, id) -> "loaded " + id);

        assertThat(result).isEqualTo(new IdempotentResult<>("loaded " + resourceId, true));
        assertThat(writes).hasValue(0);
    }

    @Test
    void known_key_with_different_request_is_rejected() {
        when(records.findByUserIdAndIdempotencyKey(userId, "key-1"))
                .thenReturn(Optional.of(record("other", UUID.randomUUID())));

        assertThatThrownBy(() -> executor.execute(userId, key, IdempotentOperation.RECORD_TRANSACTION, "fp",
                id -> writes.incrementAndGet(), (user, id) -> "loaded"))
                .isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void known_key_for_another_operation_is_rejected() {
        when(records.findByUserIdAndIdempotencyKey(userId, "key-1"))
                .thenReturn(Optional.of(record("fp", UUID.randomUUID())));

        assertThatThrownBy(() -> executor.execute(userId, key, IdempotentOperation.REVERSE_TRANSACTION, "fp",
                id -> writes.incrementAndGet(), (user, id) -> "loaded"))
                .isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void losing_a_concurrent_race_returns_the_winners_result() {
        UUID winnersResource = UUID.randomUUID();
        // First lookup: nothing yet. The claim then hits the unique index because the winner committed.
        when(records.findByUserIdAndIdempotencyKey(userId, "key-1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(record("fp", winnersResource)));
        when(records.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        IdempotentResult<String> result = executor.execute(userId, key, IdempotentOperation.RECORD_TRANSACTION, "fp",
                id -> writes.incrementAndGet(), (user, id) -> "loaded " + id);

        assertThat(result).isEqualTo(new IdempotentResult<>("loaded " + winnersResource, true));
        assertThat(writes).hasValue(0);
    }

    @Test
    void unrelated_integrity_failures_are_rethrown() {
        when(records.findByUserIdAndIdempotencyKey(any(), anyString())).thenReturn(Optional.empty());
        DataIntegrityViolationException failure = new DataIntegrityViolationException("check violation");

        assertThatThrownBy(() -> executor.execute(userId, key, IdempotentOperation.RECORD_TRANSACTION, "fp",
                id -> {
                    throw failure;
                }, (user, id) -> "loaded"))
                .isSameAs(failure);
    }

    private IdempotencyRecord record(String fingerprint, UUID resourceId) {
        return new IdempotencyRecord(UUID.randomUUID(), userId, key, IdempotentOperation.RECORD_TRANSACTION,
                fingerprint, resourceId, Instant.parse("2026-01-01T00:00:00Z"));
    }
}
