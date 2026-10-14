package com.centsible.core.deals;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A product the user watches. The query is a sanitised {@link DealQuery}; prices are INR. */
@Entity
@Table(name = "watch_item")
public class WatchItem {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, updatable = false, length = 100)
    private String query;

    @Column(name = "target_price", precision = 19, scale = 4, updatable = false)
    private BigDecimal targetPrice;

    @Column(name = "last_seen_price", precision = 19, scale = 4)
    private BigDecimal lastSeenPrice;

    @Column(name = "last_seen_store", length = 253)
    private String lastSeenStore;

    @Column(name = "last_seen_url", length = 500)
    private String lastSeenUrl;

    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected WatchItem() {
    }

    WatchItem(UUID id, UUID userId, DealQuery query, BigDecimal targetPrice, Instant now) {
        this.id = id;
        this.userId = userId;
        this.query = query.value();
        this.targetPrice = targetPrice;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void deactivate(Instant now) {
        if (active) {
            active = false;
            updatedAt = now;
        }
    }

    void checked(Instant now) {
        lastCheckedAt = now;
        updatedAt = now;
    }

    void seen(DealOffer cheapest, Instant now) {
        lastSeenPrice = cheapest.priceValue();
        lastSeenStore = cheapest.store();
        lastSeenUrl = cheapest.url();
        checked(now);
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getQuery() {
        return query;
    }

    public BigDecimal getTargetPrice() {
        return targetPrice;
    }

    public BigDecimal getLastSeenPrice() {
        return lastSeenPrice;
    }

    public String getLastSeenStore() {
        return lastSeenStore;
    }

    public String getLastSeenUrl() {
        return lastSeenUrl;
    }

    public Instant getLastCheckedAt() {
        return lastCheckedAt;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Long getVersion() {
        return version;
    }
}
