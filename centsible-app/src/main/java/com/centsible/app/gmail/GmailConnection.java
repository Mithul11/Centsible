package com.centsible.app.gmail;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/** A user's Gmail connection. The refresh token is held only as ciphertext; access tokens are never stored. */
@Entity
@Table(name = "gmail_connection")
public class GmailConnection {

    public enum Status { PENDING, CONNECTED }

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(name = "oauth_state_hash", length = 64)
    private String oauthStateHash;

    @Column(name = "oauth_state_expires_at")
    private Instant oauthStateExpiresAt;

    @Column(name = "refresh_token_ciphertext")
    private byte[] refreshTokenCiphertext;

    @Column(name = "connected_at")
    private Instant connectedAt;

    @Column(name = "last_fetched_at")
    private Instant lastFetchedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected GmailConnection() {
    }

    GmailConnection(UUID userId, Instant now) {
        this.userId = userId;
        this.status = Status.PENDING;
        this.createdAt = now;
    }

    void startConnect(String stateHash, Instant expiresAt) {
        this.oauthStateHash = stateHash;
        this.oauthStateExpiresAt = expiresAt;
    }

    boolean stateMatches(String stateHash, Instant now) {
        return oauthStateHash != null && oauthStateHash.equals(stateHash) && oauthStateExpiresAt != null
                && now.isBefore(oauthStateExpiresAt);
    }

    void connected(byte[] ciphertext, Instant now) {
        this.status = Status.CONNECTED;
        this.refreshTokenCiphertext = ciphertext;
        this.connectedAt = now;
        this.oauthStateHash = null;
        this.oauthStateExpiresAt = null;
    }

    void fetchedUntil(Instant instant) {
        this.lastFetchedAt = instant;
    }

    public UUID getUserId() {
        return userId;
    }

    public Status getStatus() {
        return status;
    }

    byte[] getRefreshTokenCiphertext() {
        return refreshTokenCiphertext;
    }

    public Instant getConnectedAt() {
        return connectedAt;
    }

    public Instant getLastFetchedAt() {
        return lastFetchedAt;
    }
}
