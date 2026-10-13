package com.centsible.core.plan;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

/** A future one-off expense or income. Cancelled rather than deleted. Guarded by {@code @Version}. */
@Entity
@Table(name = "planned_event")
public class PlannedEvent {

    public enum Kind {
        EXPENSE, INCOME
    }

    public enum Status {
        PLANNED, CANCELLED
    }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 100)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind kind;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "planned_date", nullable = false)
    private LocalDate plannedDate;

    @Column(length = 64)
    private String category;

    @Column(length = 200)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected PlannedEvent() {
    }

    PlannedEvent(UUID id, UUID userId, Instant now) {
        this.id = id;
        this.userId = userId;
        this.status = Status.PLANNED;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void apply(String newTitle, Kind newKind, Money newAmount, LocalDate newDate, String newCategory, String newNote,
               Instant now) {
        this.title = newTitle;
        this.kind = newKind;
        this.amount = newAmount.toBigDecimal();
        this.currencyCode = newAmount.currency().getCurrencyCode();
        this.plannedDate = newDate;
        this.category = newCategory;
        this.note = newNote;
        this.updatedAt = now;
    }

    void cancel(Instant now) {
        this.status = Status.CANCELLED;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public Kind getKind() {
        return kind;
    }

    public Money getAmount() {
        return Money.of(amount, getCurrency());
    }

    public Currency getCurrency() {
        return Currency.getInstance(currencyCode);
    }

    public LocalDate getPlannedDate() {
        return plannedDate;
    }

    public String getCategory() {
        return category;
    }

    public String getNote() {
        return note;
    }

    public Status getStatus() {
        return status;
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
