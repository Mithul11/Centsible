package com.centsible.app.deals;

import com.centsible.core.deals.DealSearchService;
import com.centsible.core.deals.WatchlistService;
import com.centsible.core.deals.WatchlistService.CheckOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/**
 * Daily price check of every active watchlist item. Exists only with {@code centsible.deals.watch.enabled=true}
 * and does nothing while no search provider is configured. One search per item; one item's failure does not stop
 * the others. Alerts are in-app rows only (no email or push). Logs carry counts and exception types only.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = DealWatchJob.ENABLED, havingValue = "true")
public class DealWatchJob {

    static final String ENABLED = "centsible.deals.watch.enabled";
    private static final Logger log = LoggerFactory.getLogger(DealWatchJob.class);

    private final WatchlistService watchlist;
    private final DealSearchService search;

    public DealWatchJob(WatchlistService watchlist, DealSearchService search) {
        this.watchlist = watchlist;
        this.search = search;
    }

    @Scheduled(cron = "${centsible.deals.watch.cron:0 0 9 * * *}", zone = "${centsible.deals.watch.zone:Asia/Kolkata}")
    public void run() {
        runOnce();
    }

    /** One pass over every active item; returns the count per outcome. */
    Map<CheckOutcome, Integer> runOnce() {
        Map<CheckOutcome, Integer> counts = new EnumMap<>(CheckOutcome.class);
        if (!search.enabled()) {
            log.info("Deal watch skipped: no search provider configured.");
            return counts;
        }
        int failed = 0;
        for (UUID id : watchlist.activeItemIds()) {
            try {
                counts.merge(watchlist.check(id), 1, Integer::sum);
            } catch (RuntimeException e) {
                failed++;
                log.warn("Deal watch failed for one item ({})", e.getClass().getSimpleName());
            }
        }
        log.info("Deal watch: {}, failed={}", counts, failed);
        return counts;
    }
}
