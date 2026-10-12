package com.centsible.app.auth;

import com.centsible.app.security.OpaqueTokens;
import com.centsible.app.security.TokenProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/** Issues, rotates and revokes refresh tokens. Only SHA-256 hashes are stored. */
@Service
public class RefreshTokenService {

    public static final String TOKEN_PREFIX = "cts_rt_";

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final RefreshTokenRepository repository;
    private final OpaqueTokens tokens;
    private final TokenProperties properties;
    private final Clock clock;

    public RefreshTokenService(RefreshTokenRepository repository, OpaqueTokens tokens,
                               TokenProperties properties, Clock clock) {
        this.repository = repository;
        this.tokens = tokens;
        this.properties = properties;
        this.clock = clock;
    }

    /** Starts a new token family, e.g. on login. Returns the raw token. */
    @Transactional
    public String issueForNewSession(UUID userId) {
        return issue(userId, UUID.randomUUID()).rawToken();
    }

    /**
     * Exchanges a refresh token for a new one in the same family. Presenting a token that was
     * already rotated or revoked is treated as theft: the whole family is revoked. That revocation
     * must commit even though the call fails, hence {@code noRollbackFor}.
     */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public Rotation rotate(String rawToken) {
        RefreshToken current = repository.findByTokenHash(tokens.hash(rawToken))
                .orElseThrow(InvalidRefreshTokenException::new);
        Instant now = clock.instant();

        if (current.isRevoked()) {
            int revoked = repository.revokeFamily(current.getFamilyId(), now);
            log.warn("Refresh token reuse detected for user {}; revoked {} token(s) in family {}",
                    current.getUserId(), revoked, current.getFamilyId());
            throw new InvalidRefreshTokenException();
        }
        if (current.isExpired(now)) {
            throw new InvalidRefreshTokenException();
        }

        Issued successor = issue(current.getUserId(), current.getFamilyId());
        current.markReplaced(successor.id(), now);
        return new Rotation(current.getUserId(), successor.rawToken());
    }

    /** Revokes the family of the given token if it belongs to the user. Unknown tokens are ignored. */
    @Transactional
    public void revokeSession(String rawToken, UUID userId) {
        repository.findByTokenHash(tokens.hash(rawToken))
                .filter(token -> token.getUserId().equals(userId))
                .ifPresent(token -> repository.revokeFamily(token.getFamilyId(), clock.instant()));
    }

    private Issued issue(UUID userId, UUID familyId) {
        String raw = tokens.generate(TOKEN_PREFIX);
        Instant now = clock.instant();
        RefreshToken token = new RefreshToken(UUID.randomUUID(), userId, familyId, tokens.hash(raw),
                now, now.plus(properties.refreshTokenTtl()));
        repository.save(token);
        return new Issued(token.getId(), raw);
    }

    private record Issued(UUID id, String rawToken) {
    }

    public record Rotation(UUID userId, String rawToken) {
        @Override
        public String toString() {
            return "Rotation[userId=" + userId + ", rawToken=<redacted>]";
        }
    }
}
