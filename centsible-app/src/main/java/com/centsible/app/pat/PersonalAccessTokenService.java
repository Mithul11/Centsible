package com.centsible.app.pat;

import com.centsible.app.security.OpaqueTokens;
import com.centsible.app.web.ResourceNotFoundException;
import com.centsible.core.auth.Scope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Scoped personal access tokens: stored hashed, shown once, always expiring, revocable.
 * Every lookup is scoped to the owning user.
 */
@Service
public class PersonalAccessTokenService {

    public static final String TOKEN_PREFIX = "cts_pat_";

    private static final int DISPLAY_PREFIX_LENGTH = TOKEN_PREFIX.length() + 6;

    private final PersonalAccessTokenRepository repository;
    private final OpaqueTokens tokens;
    private final Clock clock;

    public PersonalAccessTokenService(PersonalAccessTokenRepository repository, OpaqueTokens tokens, Clock clock) {
        this.repository = repository;
        this.tokens = tokens;
        this.clock = clock;
    }

    @Transactional
    public CreatedToken create(UUID userId, String name, Collection<String> scopeValues, int expiresInDays) {
        Set<Scope> scopes = parseScopes(scopeValues);
        String raw = tokens.generate(TOKEN_PREFIX);
        Instant now = clock.instant();
        PersonalAccessToken token = new PersonalAccessToken(UUID.randomUUID(), userId, name.trim(),
                raw.substring(0, DISPLAY_PREFIX_LENGTH), tokens.hash(raw), scopes,
                now, now.plus(Duration.ofDays(expiresInDays)));
        repository.save(token);
        return new CreatedToken(token, raw);
    }

    @Transactional(readOnly = true)
    public List<PersonalAccessToken> list(UUID userId) {
        return repository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    @Transactional
    public void revoke(UUID userId, UUID tokenId) {
        repository.findByIdAndUserId(tokenId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Token"))
                .revoke(clock.instant());
    }

    /** Resolves a raw bearer token. Empty if unknown, expired or revoked. */
    @Transactional
    public Optional<AuthenticatedToken> authenticate(String rawToken) {
        Instant now = clock.instant();
        return repository.findByTokenHash(tokens.hash(rawToken))
                .filter(token -> token.isUsable(now))
                .map(token -> {
                    token.recordUse(now);
                    return new AuthenticatedToken(token.getUserId(), token.getId(), token.getScopes());
                });
    }

    private static Set<Scope> parseScopes(Collection<String> values) {
        Set<Scope> scopes = EnumSet.noneOf(Scope.class);
        for (String value : values) {
            try {
                scopes.add(Scope.fromValue(value));
            } catch (IllegalArgumentException e) {
                throw new InvalidScopeException("Unknown scope: " + value);
            }
        }
        if (scopes.isEmpty()) {
            throw new InvalidScopeException("At least one scope is required.");
        }
        return scopes;
    }

    public record CreatedToken(PersonalAccessToken token, String rawToken) {
        @Override
        public String toString() {
            return "CreatedToken[id=" + token.getId() + ", rawToken=<redacted>]";
        }
    }

    public record AuthenticatedToken(UUID userId, UUID tokenId, Set<Scope> scopes) {
    }
}
