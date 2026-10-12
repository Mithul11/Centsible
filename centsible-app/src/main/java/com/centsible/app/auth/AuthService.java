package com.centsible.app.auth;

import com.centsible.app.security.AccessTokenIssuer;
import com.centsible.app.security.AccessTokenIssuer.IssuedAccessToken;
import com.centsible.app.security.OpaqueTokens;
import com.centsible.app.security.TokenProperties;
import com.centsible.app.security.ratelimit.RateLimitProperties;
import com.centsible.app.security.ratelimit.RateLimiter;
import com.centsible.app.web.ResourceNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private final UserAccountRepository users;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokens;
    private final AccessTokenIssuer accessTokens;
    private final TokenProperties tokenProperties;
    private final Clock clock;
    private final RateLimiter rateLimiter;
    private final RateLimitProperties rateLimits;
    private final OpaqueTokens opaqueTokens;

    /** Compared against when the email is unknown, so login takes the same time either way. */
    private final String timingEqualizerHash;

    public AuthService(UserAccountRepository users, PasswordEncoder passwordEncoder,
                       RefreshTokenService refreshTokens, AccessTokenIssuer accessTokens,
                       TokenProperties tokenProperties, Clock clock,
                       RateLimiter rateLimiter, RateLimitProperties rateLimits, OpaqueTokens opaqueTokens) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.tokenProperties = tokenProperties;
        this.clock = clock;
        this.rateLimiter = rateLimiter;
        this.rateLimits = rateLimits;
        this.opaqueTokens = opaqueTokens;
        this.timingEqualizerHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public UserAccount signup(String email, String password) {
        String normalizedEmail = normalizeEmail(email);
        if (users.existsByEmail(normalizedEmail)) {
            throw new EmailAlreadyRegisteredException();
        }
        UserAccount user = new UserAccount(UUID.randomUUID(), normalizedEmail,
                passwordEncoder.encode(password), clock.instant());
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException concurrentSignup) {
            throw new EmailAlreadyRegisteredException();
        }
    }

    @Transactional
    public AuthTokens login(String email, String password) {
        String normalizedEmail = normalizeEmail(email);
        // Per-account limit against distributed guessing; the per-IP limit is in AuthRateLimitFilter.
        // The key holds a hash, so the email never reaches Redis.
        rateLimiter.consume("login:email:" + opaqueTokens.hash(normalizedEmail), rateLimits.loginPerEmail());
        UserAccount user = users.findByEmail(normalizedEmail).orElse(null);
        if (user == null) {
            passwordEncoder.matches(password, timingEqualizerHash);
            throw new InvalidCredentialsException();
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new InvalidCredentialsException();
        }
        return issueTokens(user.getId(), refreshTokens.issueForNewSession(user.getId()));
    }

    /**
     * Not transactional on purpose: {@link RefreshTokenService#rotate} must commit its
     * reuse-detection revocation even when it throws, which an enclosing transaction would undo.
     */
    public AuthTokens refresh(String rawRefreshToken) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(rawRefreshToken);
        return issueTokens(rotation.userId(), rotation.rawToken());
    }

    public void logout(String rawRefreshToken, UUID userId) {
        refreshTokens.revokeSession(rawRefreshToken, userId);
    }

    @Transactional(readOnly = true)
    public UserAccount getUser(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User"));
    }

    static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private AuthTokens issueTokens(UUID userId, String rawRefreshToken) {
        IssuedAccessToken accessToken = accessTokens.issueSessionToken(userId);
        return new AuthTokens(accessToken.value(), tokenProperties.accessTokenTtl().toSeconds(), rawRefreshToken);
    }

    public record AuthTokens(String accessToken, long expiresInSeconds, String refreshToken) {
        @Override
        public String toString() {
            return "AuthTokens[accessToken=<redacted>, expiresInSeconds=" + expiresInSeconds
                    + ", refreshToken=<redacted>]";
        }
    }
}
