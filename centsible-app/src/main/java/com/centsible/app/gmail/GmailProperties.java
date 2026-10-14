package com.centsible.app.gmail;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Gmail bank-alert import. Off unless {@code centsible.gmail.enabled=true}. Secrets come from the environment
 * ({@code GMAIL_CLIENT_ID}, {@code GMAIL_CLIENT_SECRET}, {@code GMAIL_TOKEN_ENCRYPTION_KEY}); see .env.example.
 *
 * @param tokenEncryptionKey base64 of 32 random bytes; encrypts stored refresh tokens (AES-256-GCM)
 * @param redirectUri        the frontend page Google returns to; it posts code and state to the callback endpoint
 * @param initialLookback    how far back the first fetch for a newly connected user reaches
 */
@ConfigurationProperties("centsible.gmail")
public record GmailProperties(boolean enabled, String clientId, String clientSecret, String redirectUri,
                              String tokenEncryptionKey, Duration fetchInterval, Integer maxMessagesPerRun,
                              Duration initialLookback) {

    public GmailProperties {
        fetchInterval = fetchInterval == null ? Duration.ofMinutes(15) : fetchInterval;
        maxMessagesPerRun = maxMessagesPerRun == null ? 50 : Math.min(Math.max(maxMessagesPerRun, 1), 200);
        initialLookback = initialLookback == null ? Duration.ofDays(7) : initialLookback;
    }

    /** Never prints the client secret or the encryption key. */
    @Override
    public String toString() {
        return "GmailProperties[enabled=" + enabled + ", fetchInterval=" + fetchInterval + "]";
    }
}
