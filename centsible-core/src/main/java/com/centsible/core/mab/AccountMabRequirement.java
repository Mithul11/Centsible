package com.centsible.core.mab;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;

/** The minimum average balance an account must keep each month. Guarded by {@code @Version}. */
@Entity
@Table(name = "account_mab_requirement")
public class AccountMabRequirement {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "required_mab", nullable = false, precision = 19, scale = 4)
    private BigDecimal requiredMab;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected AccountMabRequirement() {
    }

    AccountMabRequirement(UUID accountId, UUID userId, Money requiredMab, Instant now) {
        this.accountId = accountId;
        this.userId = userId;
        this.requiredMab = requiredMab.toBigDecimal();
        this.currencyCode = requiredMab.currency().getCurrencyCode();
        this.createdAt = now;
        this.updatedAt = now;
    }

    void change(Money newRequiredMab, Instant now) {
        this.requiredMab = newRequiredMab.toBigDecimal();
        this.updatedAt = now;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public UUID getUserId() {
        return userId;
    }

    public Money getRequiredMab() {
        return Money.of(requiredMab, Currency.getInstance(currencyCode));
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }
}
