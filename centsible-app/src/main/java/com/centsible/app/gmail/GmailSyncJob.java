package com.centsible.app.gmail;

import com.centsible.core.importing.email.EmailImportService.IngestSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.UUID;

/**
 * Periodically fetches new bank alert emails for every connected user and queues them as pending email imports.
 * Exists only with {@code centsible.gmail.enabled=true}. It never confirms anything: money reaches the ledger only
 * when the user previews and confirms. One user's failure does not stop the others; logs carry counts and the
 * exception type only.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = GmailConfig.ENABLED, havingValue = "true")
public class GmailSyncJob {

    private static final Logger log = LoggerFactory.getLogger(GmailSyncJob.class);

    private final GmailConnectionService gmail;

    public GmailSyncJob(GmailConnectionService gmail) {
        this.gmail = gmail;
    }

    @Scheduled(fixedDelayString = "${centsible.gmail.fetch-interval:PT15M}", initialDelayString = "PT1M")
    public void run() {
        int users = 0;
        int queued = 0;
        int failed = 0;
        for (UUID userId : gmail.connectedUsers()) {
            users++;
            try {
                IngestSummary summary = gmail.sync(userId);
                queued += summary.queued();
            } catch (RuntimeException e) {
                failed++;
                log.warn("Gmail sync failed for one user ({})", e.getClass().getSimpleName());
            }
        }
        log.info("Gmail sync: users={}, queued={}, failed={}", users, queued, failed);
    }
}
