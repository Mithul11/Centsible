package com.centsible.app.deals;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Locale;

/**
 * Deals search. {@code provider} is {@code CENTSIBLE_SEARCH_PROVIDER}: tavily, brave or none (default). Keys come only
 * from the environment ({@code TAVILY_API_KEY}, {@code BRAVE_SEARCH_API_KEY}).
 *
 * @param maxResponseBytes responses larger than this are rejected unread beyond the cap
 * @param watch            the daily watchlist price check; off unless {@code centsible.deals.watch.enabled=true}
 */
@ConfigurationProperties("centsible.deals")
public record DealsProperties(String provider, String tavilyApiKey, String braveApiKey, Duration connectTimeout,
                              Duration readTimeout, Integer maxResponseBytes, Watch watch) {

    public static final int DEFAULT_MAX_RESPONSE_BYTES = 256 * 1024;

    public record Watch(boolean enabled, String cron, String zone) {
        public Watch {
            cron = cron == null || cron.isBlank() ? "0 0 9 * * *" : cron;
            zone = zone == null || zone.isBlank() ? "Asia/Kolkata" : zone;
        }
    }

    public DealsProperties {
        provider = provider == null || provider.isBlank() ? "none" : provider.strip().toLowerCase(Locale.ROOT);
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(3) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(8) : readTimeout;
        maxResponseBytes = maxResponseBytes == null ? DEFAULT_MAX_RESPONSE_BYTES
                : Math.min(Math.max(maxResponseBytes, 1024), 2 * 1024 * 1024);
        watch = watch == null ? new Watch(false, null, null) : watch;
    }

    /** Never prints the keys. */
    @Override
    public String toString() {
        return "DealsProperties[provider=" + provider + ", watch=" + watch.enabled() + "]";
    }
}
