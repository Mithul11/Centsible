package com.centsible.core.proposal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * A change an agent suggested, waiting for the user. Only the decision (status, decided_at, applied_ref) ever
 * changes, once, from PENDING; a trigger enforces that and forbids deletes. Guarded by {@code @Version} so two
 * concurrent decisions cannot both win.
 */
@Entity
@Table(name = "proposal")
public class Proposal {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 32)
    private ProposalKind kind;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProposalStatus status;

    @Column(name = "created_by_agent", nullable = false, updatable = false, length = 64)
    private String createdByAgent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "applied_ref")
    private UUID appliedRef;

    @Version
    private Long version;

    protected Proposal() {
    }

    Proposal(UUID id, UUID userId, ProposalKind kind, String payload, String createdByAgent, Instant now) {
        this.id = id;
        this.userId = userId;
        this.kind = kind;
        this.payload = payload;
        this.status = ProposalStatus.PENDING;
        this.createdByAgent = createdByAgent;
        this.createdAt = now;
    }

    void approve(Instant now, UUID appliedRef) {
        this.status = ProposalStatus.APPROVED;
        this.decidedAt = now;
        this.appliedRef = appliedRef;
    }

    void reject(Instant now) {
        this.status = ProposalStatus.REJECTED;
        this.decidedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public ProposalKind getKind() {
        return kind;
    }

    public String getPayload() {
        return payload;
    }

    public ProposalStatus getStatus() {
        return status;
    }

    public String getCreatedByAgent() {
        return createdByAgent;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public UUID getAppliedRef() {
        return appliedRef;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }
}
