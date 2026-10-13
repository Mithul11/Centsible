package com.centsible.core.ledger;

import com.centsible.core.money.Money;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The user-visible transaction: the header of one balanced set of {@link LedgerEntry} rows.
 *
 * <p>The money fields (kind, accounts, amount, currency, date) are fixed once written; a database
 * trigger rejects changes to them and deletes. Only the descriptive details (description, category,
 * tags, splits) can be edited, under optimistic locking. A mistake in the money fields is corrected by
 * a reversal: a new transaction with {@code reversesTransactionId} set and negated entries.
 */
@Entity
@Table(name = "ledger_transaction")
public class LedgerTransaction {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private TransactionKind kind;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    /** The transfer destination, or the user's EXTERNAL account for income, expenses and opening balances. */
    @Column(name = "counter_account_id", nullable = false, updatable = false)
    private UUID counterAccountId;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "transaction_date", nullable = false, updatable = false)
    private LocalDate transactionDate;

    @Column(length = 500)
    private String description;

    @Column(length = 64)
    private String category;

    @ElementCollection
    @CollectionTable(name = "transaction_tag", joinColumns = @JoinColumn(name = "transaction_id"))
    @Column(name = "tag", nullable = false, length = 50)
    @BatchSize(size = 50)
    private Set<String> tags = new HashSet<>();

    @OneToMany(mappedBy = "transaction", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo ASC")
    @BatchSize(size = 50)
    private List<TransactionSplit> splits = new ArrayList<>();

    @Column(name = "reverses_transaction_id", updatable = false)
    private UUID reversesTransactionId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected LedgerTransaction() {
    }

    LedgerTransaction(UUID id, UUID userId, TransactionKind kind, UUID accountId, UUID counterAccountId,
                      Money amount, LocalDate transactionDate, UUID reversesTransactionId, String idempotencyKey,
                      Instant now) {
        this.id = id;
        this.userId = userId;
        this.kind = kind;
        this.accountId = accountId;
        this.counterAccountId = counterAccountId;
        this.amount = amount.toBigDecimal();
        this.currencyCode = amount.currency().getCurrencyCode();
        this.transactionDate = transactionDate;
        this.reversesTransactionId = reversesTransactionId;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Replaces the descriptive details. Inputs must already be normalised by {@link TransactionLabels}. */
    void replaceDetails(String description, String category, List<String> tags, List<SplitLine> splits, Instant now) {
        this.description = description;
        this.category = category;
        this.tags.clear();
        this.tags.addAll(tags);
        this.splits.clear();
        int lineNo = 1;
        for (SplitLine split : splits) {
            this.splits.add(new TransactionSplit(this, lineNo++, split));
        }
        this.updatedAt = now;
    }

    /** The postings this transaction made, rebuilt from its header (identical to its stored entries). */
    List<Posting> postings() {
        if (reversesTransactionId != null) {
            return Journal.reversalOf(Journal.postingsFor(kind, accountId, counterAccountId, getAmount()));
        }
        return Journal.postingsFor(kind, accountId, counterAccountId, getAmount());
    }

    public boolean isReversal() {
        return reversesTransactionId != null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public TransactionKind getKind() {
        return kind;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public UUID getCounterAccountId() {
        return counterAccountId;
    }

    public Money getAmount() {
        return Money.of(amount, getCurrency());
    }

    public Currency getCurrency() {
        return Currency.getInstance(currencyCode);
    }

    public LocalDate getTransactionDate() {
        return transactionDate;
    }

    public String getDescription() {
        return description;
    }

    public String getCategory() {
        return category;
    }

    public List<String> getTags() {
        return tags.stream().sorted().toList();
    }

    public List<SplitLine> getSplits() {
        Currency currency = getCurrency();
        return splits.stream().map(split -> split.toLine(currency)).toList();
    }

    public UUID getReversesTransactionId() {
        return reversesTransactionId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }
}
