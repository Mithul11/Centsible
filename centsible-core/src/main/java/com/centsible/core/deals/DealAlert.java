package com.centsible.core.deals;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** An in-app alert that a watched item's lowest price dropped. Append-only. */
@Entity
@Table(name = "deal_alert")
public class DealAlert {

    public enum Reason { BELOW_TARGET, PRICE_DROP }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "watch_item_id", nullable = false, updatable = false)
    private UUID watchItemId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private Reason reason;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal price;

    @Column(name = "previous_price", updatable = false, precision = 19, scale = 4)
    private BigDecimal previousPrice;

    @Column(name = "target_price", updatable = false, precision = 19, scale = 4)
    private BigDecimal targetPrice;

    @Column(nullable = false, updatable = false, length = 253)
    private String store;

    @Column(nullable = false, updatable = false, length = 500)
    private String url;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DealAlert() {
    }

    DealAlert(UUID id, WatchItem item, Reason reason, DealOffer offer, BigDecimal previousPrice, Instant now) {
        this.id = id;
        this.userId = item.getUserId();
        this.watchItemId = item.getId();
        this.reason = reason;
        this.price = offer.priceValue();
        this.previousPrice = previousPrice;
        this.targetPrice = item.getTargetPrice();
        this.store = offer.store();
        this.url = offer.url();
        this.createdAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getWatchItemId() {
        return watchItemId;
    }

    public Reason getReason() {
        return reason;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public BigDecimal getPreviousPrice() {
        return previousPrice;
    }

    public BigDecimal getTargetPrice() {
        return targetPrice;
    }

    public String getStore() {
        return store;
    }

    public String getUrl() {
        return url;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
