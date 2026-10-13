package com.centsible.core.goal;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

/** An append-only movement towards (positive) or away from (negative) a savings goal. */
@Entity
@Immutable
@Table(name = "goal_contribution")
public class GoalContribution {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "goal_id", nullable = false, updatable = false)
    private UUID goalId;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "contribution_date", nullable = false, updatable = false)
    private LocalDate contributionDate;

    @Column(updatable = false, length = 200)
    private String note;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected GoalContribution() {
    }

    GoalContribution(UUID id, UUID userId, UUID goalId, Money amount, LocalDate date, String note,
                     String idempotencyKey, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.goalId = goalId;
        this.amount = amount.toBigDecimal();
        this.currencyCode = amount.currency().getCurrencyCode();
        this.contributionDate = date;
        this.note = note;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getGoalId() {
        return goalId;
    }

    public Money getAmount() {
        return Money.of(amount, Currency.getInstance(currencyCode));
    }

    public LocalDate getContributionDate() {
        return contributionDate;
    }

    public String getNote() {
        return note;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
