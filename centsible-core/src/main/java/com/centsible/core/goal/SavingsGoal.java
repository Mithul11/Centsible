package com.centsible.core.goal;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

/**
 * A savings goal. The saved amount is derived from its contributions, never stored. Guarded by {@code @Version}.
 * An archived goal ({@code archivedAt} set) is kept with its contributions but no longer counts towards
 * safe-to-spend and is hidden from the default goal list.
 */
@Entity
@Table(name = "savings_goal")
public class SavingsGoal {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "target_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal targetAmount;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Version
    private Long version;

    protected SavingsGoal() {
    }

    SavingsGoal(UUID id, UUID userId, String name, Money target, LocalDate targetDate, Instant now) {
        this.id = id;
        this.userId = userId;
        this.name = name;
        this.targetAmount = target.toBigDecimal();
        this.currencyCode = target.currency().getCurrencyCode();
        this.targetDate = targetDate;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void change(String newName, Money newTarget, LocalDate newTargetDate, Instant now) {
        this.name = newName;
        this.targetAmount = newTarget.toBigDecimal();
        this.targetDate = newTargetDate;
        this.updatedAt = now;
    }

    void archive(Instant now) {
        this.archivedAt = now;
        this.updatedAt = now;
    }

    public boolean isArchived() {
        return archivedAt != null;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public Money getTarget() {
        return Money.of(targetAmount, getCurrency());
    }

    public Currency getCurrency() {
        return Currency.getInstance(currencyCode);
    }

    public LocalDate getTargetDate() {
        return targetDate;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }
}
