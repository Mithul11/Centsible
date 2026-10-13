package com.centsible.core.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only provenance of a recorded transaction: its source, external reference, dedup key and any
 * prompt-injection flags found in its description. Written with the ledger entries, in the same transaction.
 */
@Entity
@Table(name = "transaction_origin")
public class TransactionOrigin implements Persistable<UUID> {

    @Id
    @Column(name = "transaction_id")
    private UUID transactionId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private TransactionSource source;

    @Column(updatable = false, length = 100)
    private String reference;

    @Column(name = "dedup_hash", updatable = false, length = 64)
    private String dedupHash;

    @Column(name = "injection_flags", updatable = false, length = 255)
    private String injectionFlags;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean isNew = true;

    protected TransactionOrigin() {
    }

    TransactionOrigin(UUID transactionId, UUID userId, TransactionSource source, String reference, String dedupHash,
                      String injectionFlags, Instant createdAt) {
        this.transactionId = transactionId;
        this.userId = userId;
        this.source = source;
        this.reference = reference;
        this.dedupHash = dedupHash;
        this.injectionFlags = injectionFlags;
        this.createdAt = createdAt;
    }

    @Override
    public UUID getId() {
        return transactionId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public UUID getUserId() {
        return userId;
    }

    public TransactionSource getSource() {
        return source;
    }

    public String getReference() {
        return reference;
    }

    public String getDedupHash() {
        return dedupHash;
    }

    public String getInjectionFlags() {
        return injectionFlags;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
