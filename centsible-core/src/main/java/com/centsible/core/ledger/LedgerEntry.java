package com.centsible.core.ledger;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

/**
 * One signed, append-only line of the double-entry ledger. Entries are never updated or deleted
 * (enforced by a database trigger as well); corrections are new, reversing entries. The entries of one
 * transaction always sum to zero (a deferred constraint trigger checks this at commit).
 */
@Entity
@Immutable
@Table(name = "ledger_entry")
public class LedgerEntry implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "entry_date", nullable = false, updatable = false)
    private LocalDate entryDate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean isNew = true;

    protected LedgerEntry() {
    }

    LedgerEntry(UUID id, UUID userId, UUID transactionId, Posting posting, LocalDate entryDate, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.transactionId = transactionId;
        this.accountId = posting.accountId();
        this.amount = posting.amount().toBigDecimal();
        this.currencyCode = posting.amount().currency().getCurrencyCode();
        this.entryDate = entryDate;
        this.createdAt = createdAt;
    }

    public Posting toPosting() {
        return new Posting(accountId, getAmount());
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

    public UUID getTransactionId() {
        return transactionId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public Money getAmount() {
        return Money.of(amount, Currency.getInstance(currencyCode));
    }

    public LocalDate getEntryDate() {
        return entryDate;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
