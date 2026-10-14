package com.centsible.core.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** One audited tool call. Append-only (enforced by a trigger). Never holds free text or PII. */
@Entity
@Table(name = "tool_audit")
public class ToolAuditEntry {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, updatable = false, length = 64)
    private String agent;

    @Column(nullable = false, updatable = false, length = 64)
    private String tool;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private ToolAuditOutcome outcome;

    @Column(name = "argument_summary", nullable = false, updatable = false, length = 500)
    private String argumentSummary;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ToolAuditEntry() {
    }

    ToolAuditEntry(UUID id, UUID userId, String agent, String tool, ToolAuditOutcome outcome, String argumentSummary,
                   Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.agent = agent;
        this.tool = tool;
        this.outcome = outcome;
        this.argumentSummary = argumentSummary;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getAgent() {
        return agent;
    }

    public String getTool() {
        return tool;
    }

    public ToolAuditOutcome getOutcome() {
        return outcome;
    }

    public String getArgumentSummary() {
        return argumentSummary;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
