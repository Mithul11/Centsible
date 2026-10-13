package com.centsible.core.categorization;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/** One of a user's categorization rules. Rules are per user and only ever suggest a category. */
@Entity
@Table(name = "category_rule")
public class CategoryRule {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "match_type", nullable = false, updatable = false, length = 16)
    private RuleMatchType matchType;

    @Column(nullable = false, updatable = false, length = 200)
    private String pattern;

    @Column(nullable = false, length = 64)
    private String category;

    @Column(nullable = false)
    private int priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RuleOrigin origin;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private Long version;

    protected CategoryRule() {
    }

    CategoryRule(UUID id, UUID userId, RuleMatchType matchType, String pattern, String category, int priority,
                 RuleOrigin origin, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.matchType = matchType;
        this.pattern = pattern;
        this.category = category;
        this.priority = priority;
        this.origin = origin;
        this.createdAt = createdAt;
    }

    void changeCategory(String category) {
        this.category = category;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public RuleMatchType getMatchType() {
        return matchType;
    }

    public String getPattern() {
        return pattern;
    }

    public String getCategory() {
        return category;
    }

    public int getPriority() {
        return priority;
    }

    public RuleOrigin getOrigin() {
        return origin;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }
}
