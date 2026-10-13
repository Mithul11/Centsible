package com.centsible.core.budget;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Currency;
import java.util.UUID;

/** A monthly spending limit for one category. Guarded by {@code @Version}. */
@Entity
@Table(name = "budget")
public class Budget {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, updatable = false, length = 64)
    private String category;

    @Column(name = "month_start", nullable = false, updatable = false)
    private LocalDate monthStart;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "fixed_cost", nullable = false)
    private boolean fixedCost;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected Budget() {
    }

    Budget(UUID id, UUID userId, String category, YearMonth month, Money amount, boolean fixedCost, Instant now) {
        this.id = id;
        this.userId = userId;
        this.category = category;
        this.monthStart = month.atDay(1);
        this.amount = amount.toBigDecimal();
        this.currencyCode = amount.currency().getCurrencyCode();
        this.fixedCost = fixedCost;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void change(Money newAmount, boolean newFixedCost, Instant now) {
        this.amount = newAmount.toBigDecimal();
        this.fixedCost = newFixedCost;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getCategory() {
        return category;
    }

    public YearMonth getMonth() {
        return YearMonth.from(monthStart);
    }

    public Money getAmount() {
        return Money.of(amount, getCurrency());
    }

    public Currency getCurrency() {
        return Currency.getInstance(currencyCode);
    }

    public boolean isFixedCost() {
        return fixedCost;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }
}
