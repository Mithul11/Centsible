package com.centsible.app.gmail;

import com.centsible.app.security.OpaqueTokens;
import com.centsible.app.web.InvalidRequestException;
import com.centsible.core.importing.email.AlertEmail;
import com.centsible.core.importing.email.EmailImportService;
import com.centsible.core.importing.email.EmailImportService.IngestSummary;
import com.centsible.core.importing.email.GmailClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Connects a user's Gmail (read-only scope), stores only the encrypted refresh token, and pulls new bank alerts
 * into pending email imports. Never confirms anything into the ledger. Logs counts only: never tokens, codes,
 * states or email content.
 */
@Service
public class GmailConnectionService {

    private static final Logger log = LoggerFactory.getLogger(GmailConnectionService.class);
    private static final Duration STATE_TTL = Duration.ofMinutes(10);

    private final GmailConnectionRepository connections;
    private final EmailImportService emailImports;
    private final ObjectProvider<GmailClient> client;
    private final ObjectProvider<TokenCipher> cipher;
    private final OpaqueTokens tokens;
    private final GmailProperties properties;
    private final Clock clock;

    public GmailConnectionService(GmailConnectionRepository connections, EmailImportService emailImports,
                                  ObjectProvider<GmailClient> client, ObjectProvider<TokenCipher> cipher,
                                  OpaqueTokens tokens, GmailProperties properties, Clock clock) {
        this.connections = connections;
        this.emailImports = emailImports;
        this.client = client;
        this.cipher = cipher;
        this.tokens = tokens;
        this.properties = properties;
        this.clock = clock;
    }

    public record Status(boolean enabled, boolean connected, Instant connectedAt, Instant lastFetchedAt) {
    }

    @Transactional(readOnly = true)
    public Status status(UUID userId) {
        return connections.findById(userId)
                .filter(c -> c.getStatus() == GmailConnection.Status.CONNECTED)
                .map(c -> new Status(properties.enabled(), true, c.getConnectedAt(), c.getLastFetchedAt()))
                .orElse(new Status(properties.enabled(), false, null, null));
    }

    /** Starts OAuth: returns Google's consent URL. The one-time state is stored hashed, for ten minutes. */
    @Transactional
    public String startConnect(UUID userId) {
        GmailClient gmail = requireClient();
        String state = tokens.generate("gst_");
        GmailConnection connection = connections.findById(userId)
                .orElseGet(() -> new GmailConnection(userId, clock.instant()));
        connection.startConnect(tokens.hash(state), clock.instant().plus(STATE_TTL));
        connections.save(connection);
        return gmail.authorizationUrl(state);
    }

    /** Completes OAuth with the code and state Google returned to the frontend. */
    @Transactional
    public Status completeConnect(UUID userId, String code, String state) {
        GmailClient gmail = requireClient();
        GmailConnection connection = connections.findById(userId)
                .filter(c -> c.stateMatches(tokens.hash(state), clock.instant()))
                .orElseThrow(() -> new InvalidRequestException("The Gmail connection request is invalid or expired."));
        String refreshToken = gmail.exchangeCode(code);
        connection.connected(cipher.getObject().encrypt(userId, refreshToken), clock.instant());
        connections.save(connection);
        return status(userId);
    }

    /** Deletes the stored token (and revokes it at Google, best effort). Pending imports are kept. */
    @Transactional
    public void disconnect(UUID userId) {
        connections.findById(userId).ifPresent(connection -> {
            GmailClient gmail = client.getIfAvailable();
            TokenCipher tokenCipher = cipher.getIfAvailable();
            if (gmail != null && tokenCipher != null && connection.getRefreshTokenCiphertext() != null) {
                try {
                    gmail.revoke(tokenCipher.decrypt(userId, connection.getRefreshTokenCiphertext()));
                } catch (RuntimeException e) {
                    log.warn("Gmail token revocation failed ({})", e.getClass().getSimpleName());
                }
            }
            connections.delete(connection);
        });
    }

    @Transactional(readOnly = true)
    public List<UUID> connectedUsers() {
        return connections.connectedUserIds();
    }

    /** Fetches alerts received since the last run and queues them as pending imports. */
    @Transactional
    public IngestSummary sync(UUID userId) {
        GmailClient gmail = requireClient();
        GmailConnection connection = connections.findById(userId)
                .filter(c -> c.getStatus() == GmailConnection.Status.CONNECTED)
                .orElseThrow(() -> new InvalidRequestException("Gmail is not connected."));
        Instant since = connection.getLastFetchedAt() != null ? connection.getLastFetchedAt()
                : clock.instant().minus(properties.initialLookback());
        String refreshToken = cipher.getObject().decrypt(userId, connection.getRefreshTokenCiphertext());
        List<AlertEmail> emails = gmail.fetchAlerts(refreshToken, emailImports.senderDomains(), since,
                properties.maxMessagesPerRun());
        IngestSummary summary = emailImports.ingest(userId, emails);
        connection.fetchedUntil(emails.stream().map(AlertEmail::receivedAt).max(Comparator.naturalOrder())
                .filter(latest -> latest.isAfter(since)).orElse(since));
        connections.save(connection);
        return summary;
    }

    private GmailClient requireClient() {
        GmailClient gmail = properties.enabled() ? client.getIfAvailable() : null;
        if (gmail == null) {
            throw new GmailDisabledException();
        }
        return gmail;
    }
}
