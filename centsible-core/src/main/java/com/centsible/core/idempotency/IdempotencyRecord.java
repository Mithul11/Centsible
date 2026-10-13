package com.centsible.core.idempotency;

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
 * Claims an idempotency key for one user. The {@code (user_id, idempotency_key)} unique constraint is
 * what makes a duplicate write impossible even under concurrent retries.
 */
@Entity
@Table(name = "idempotency_record")
public class IdempotencyRecord implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private IdempotentOperation operation;

    @Column(name = "request_fingerprint", nullable = false, updatable = false)
    private String requestFingerprint;

    /** The account or transaction the original request created. */
    @Column(name = "resource_id", nullable = false, updatable = false)
    private UUID resourceId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean isNew = true;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(UUID id, UUID userId, IdempotencyKey key, IdempotentOperation operation,
                             String requestFingerprint, UUID resourceId, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.idempotencyKey = key.value();
        this.operation = operation;
        this.requestFingerprint = requestFingerprint;
        this.resourceId = resourceId;
        this.createdAt = createdAt;
    }

    /** True when a retry carries the same operation and the same request content. */
    public boolean matches(IdempotentOperation operation, String requestFingerprint) {
        return this.operation == operation && this.requestFingerprint.equals(requestFingerprint);
    }

    @Override
    public UUID getId() {
        return id;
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

    public UUID getUserId() {
        return userId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public IdempotentOperation getOperation() {
        return operation;
    }

    public UUID getResourceId() {
        return resourceId;
    }
}
