package com.centsible.core.loan;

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
 * A loan with a reducing-balance EMI. Its terms and stored schedule never change; the outstanding amount is
 * derived from the schedule, not stored. Guarded by {@code @Version}.
 */
@Entity
@Table(name = "loan")
public class Loan {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal principal;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "annual_rate_percent", nullable = false, updatable = false, precision = 7, scale = 4)
    private BigDecimal annualRatePercent;

    @Column(name = "tenure_months", nullable = false, updatable = false)
    private int tenureMonths;

    @Column(name = "first_due_date", nullable = false, updatable = false)
    private LocalDate firstDueDate;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal emi;

    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private Long version;

    protected Loan() {
    }

    Loan(UUID id, UUID userId, String name, Money principal, BigDecimal annualRatePercent, int tenureMonths,
         LocalDate firstDueDate, Money emi, UUID accountId, String idempotencyKey, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.name = name;
        this.principal = principal.toBigDecimal();
        this.currencyCode = principal.currency().getCurrencyCode();
        this.annualRatePercent = annualRatePercent;
        this.tenureMonths = tenureMonths;
        this.firstDueDate = firstDueDate;
        this.emi = emi.toBigDecimal();
        this.accountId = accountId;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = createdAt;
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

    public Currency getCurrency() {
        return Currency.getInstance(currencyCode);
    }

    public Money getPrincipal() {
        return Money.of(principal, getCurrency());
    }

    public BigDecimal getAnnualRatePercent() {
        return annualRatePercent;
    }

    public int getTenureMonths() {
        return tenureMonths;
    }

    public LocalDate getFirstDueDate() {
        return firstDueDate;
    }

    public Money getEmi() {
        return Money.of(emi, getCurrency());
    }

    public UUID getAccountId() {
        return accountId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }
}
