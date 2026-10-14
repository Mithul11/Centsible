package com.centsible.core.deals;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.money.Money;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The deals watchlist: at most {@value #MAX_ACTIVE_ITEMS} active items per user, each a sanitised product query with
 * an optional INR target price. The daily check ({@link #check(UUID)}) records the lowest parseable price found and
 * creates an in-app {@link DealAlert} when the price falls below the target (first time it crosses) or below the
 * last price seen. Every user-facing method is scoped by user; another user's item is "not found".
 */
@Service
public class WatchlistService {

    public static final int MAX_ACTIVE_ITEMS = 20;
    public static final int MAX_ALERTS = 50;

    public record WatchItemView(UUID id, String query, Money targetPrice, Money lastSeenPrice, String lastSeenStore,
                                String lastSeenUrl, Instant lastCheckedAt, boolean active, Instant createdAt) {
        static WatchItemView of(WatchItem w) {
            return new WatchItemView(w.getId(), w.getQuery(), inr(w.getTargetPrice()), inr(w.getLastSeenPrice()),
                    w.getLastSeenStore(), w.getLastSeenUrl(), w.getLastCheckedAt(), w.isActive(), w.getCreatedAt());
        }
    }

    public record DealAlertView(UUID id, UUID watchItemId, DealAlert.Reason reason, Money price, Money previousPrice,
                                Money targetPrice, String store, String url, Instant createdAt) {
        static DealAlertView of(DealAlert a) {
            return new DealAlertView(a.getId(), a.getWatchItemId(), a.getReason(), inr(a.getPrice()),
                    inr(a.getPreviousPrice()), inr(a.getTargetPrice()), a.getStore(), a.getUrl(), a.getCreatedAt());
        }
    }

    /** What one daily check did. */
    public enum CheckOutcome { SKIPPED, NO_PRICE, CHECKED, ALERTED }

    private final WatchItemRepository items;
    private final DealAlertRepository alerts;
    private final DealSearchService search;
    private final Clock clock;

    public WatchlistService(WatchItemRepository items, DealAlertRepository alerts, DealSearchService search,
                            Clock clock) {
        this.items = items;
        this.alerts = alerts;
        this.search = search;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<WatchItemView> list(UUID userId) {
        return items.findByUserIdOrderByCreatedAtDesc(userId).stream().map(WatchItemView::of).toList();
    }

    /** @param targetPrice optional, INR and positive */
    @Transactional
    public WatchItemView add(UUID userId, String query, Money targetPrice) {
        DealQuery q = DealQuery.of(query);
        if (targetPrice != null && (!targetPrice.currency().equals(Money.INR) || !targetPrice.isPositive())) {
            throw new DomainValidationException("The target price must be a positive INR amount.");
        }
        if (items.countByUserIdAndActiveTrue(userId) >= MAX_ACTIVE_ITEMS) {
            throw new ConflictException("You can watch at most " + MAX_ACTIVE_ITEMS
                    + " items. Deactivate one before adding another.");
        }
        WatchItem item = new WatchItem(UUID.randomUUID(), userId, q,
                targetPrice == null ? null : targetPrice.toBigDecimal(), clock.instant());
        return WatchItemView.of(items.save(item));
    }

    @Transactional
    public WatchItemView deactivate(UUID userId, UUID id) {
        WatchItem item = items.findByIdAndUserId(id, userId).orElseThrow(() -> new NotFoundException("Watch item"));
        item.deactivate(clock.instant());
        return WatchItemView.of(item);
    }

    @Transactional(readOnly = true)
    public List<DealAlertView> alerts(UUID userId) {
        return alerts.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, MAX_ALERTS)).stream()
                .map(DealAlertView::of).toList();
    }

    /** IDs of every active item, least recently checked first. For the daily job only. */
    @Transactional(readOnly = true)
    public List<UUID> activeItemIds() {
        return items.findActiveIds();
    }

    /**
     * Searches one item and records the lowest parseable price. Unparseable prices are skipped.
     *
     * @throws DealSearchException when the provider is not configured or fails (the item is left unchanged)
     */
    @Transactional
    public CheckOutcome check(UUID itemId) {
        Optional<WatchItem> found = items.findById(itemId);
        if (found.isEmpty() || !found.get().isActive()) {
            return CheckOutcome.SKIPPED;
        }
        WatchItem item = found.get();
        DealSearchResult result = search.search(DealQuery.of(item.getQuery()));
        Instant now = clock.instant();
        Optional<DealOffer> cheapest = result.cheapest();
        if (cheapest.isEmpty()) {
            item.checked(now);
            return CheckOutcome.NO_PRICE;
        }
        DealOffer offer = cheapest.get();
        BigDecimal previous = item.getLastSeenPrice();
        DealAlert.Reason reason = alertReason(offer.priceValue(), previous, item.getTargetPrice());
        item.seen(offer, now);
        if (reason == null) {
            return CheckOutcome.CHECKED;
        }
        alerts.save(new DealAlert(UUID.randomUUID(), item, reason, offer, previous, now));
        return CheckOutcome.ALERTED;
    }

    /**
     * BELOW_TARGET when the price is under the target and either was not before or dropped further; PRICE_DROP when
     * it is under the last price seen; otherwise null. All comparisons with {@code compareTo}.
     */
    static DealAlert.Reason alertReason(BigDecimal price, BigDecimal previous, BigDecimal target) {
        boolean dropped = previous != null && price.compareTo(previous) < 0;
        if (target != null && price.compareTo(target) < 0
                && (previous == null || previous.compareTo(target) >= 0 || dropped)) {
            return DealAlert.Reason.BELOW_TARGET;
        }
        return dropped ? DealAlert.Reason.PRICE_DROP : null;
    }

    private static Money inr(BigDecimal value) {
        return value == null ? null : Money.inr(value);
    }
}
