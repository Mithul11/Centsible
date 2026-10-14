package com.centsible.core.plan;

import com.centsible.core.money.Money;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/**
 * A month's plan. Created as {@link Status#DRAFT}; only an explicit user action approves it, after which neither the
 * plan nor its items change (a database trigger enforces this too). A draft may instead be
 * {@link Status#DISCARDED}: it is kept (plans are never deleted) but is frozen the same way. Guarded by
 * {@code @Version}.
 */
@Entity
@Table(name = "monthly_plan")
public class MonthlyPlan {

    public enum Status {
        DRAFT, APPROVED, DISCARDED
    }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "month_start", nullable = false, updatable = false)
    private LocalDate monthStart;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(length = 500)
    private String note;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Version
    private Long version;

    @OneToMany(mappedBy = "plan", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo ASC")
    private List<PlanItem> items = new ArrayList<>();

    protected MonthlyPlan() {
    }

    MonthlyPlan(UUID id, UUID userId, YearMonth month, Currency currency, Instant now) {
        this.id = id;
        this.userId = userId;
        this.monthStart = month.atDay(1);
        this.status = Status.DRAFT;
        this.currencyCode = currency.getCurrencyCode();
        this.createdAt = now;
        this.updatedAt = now;
    }

    void replace(String newNote, List<PlanLine> lines, Instant now) {
        this.note = newNote;
        this.items.clear();
        int lineNo = 1;
        for (PlanLine line : lines) {
            items.add(new PlanItem(UUID.randomUUID(), this, lineNo++, line.kind(), line.category(), line.amount()));
        }
        this.updatedAt = now;
    }

    void approve(Instant now) {
        this.status = Status.APPROVED;
        this.approvedAt = now;
        this.updatedAt = now;
    }

    void discard(Instant now) {
        this.status = Status.DISCARDED;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public YearMonth getMonth() {
        return YearMonth.from(monthStart);
    }

    public Status getStatus() {
        return status;
    }

    public String getNote() {
        return note;
    }

    public Currency getCurrency() {
        return Currency.getInstance(currencyCode);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getApprovedAt() {
        return approvedAt;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }

    public List<PlanLine> getLines() {
        return items.stream()
                .map(item -> new PlanLine(item.getKind(), item.getCategory(), Money.of(item.getAmount(), getCurrency())))
                .toList();
    }
}
