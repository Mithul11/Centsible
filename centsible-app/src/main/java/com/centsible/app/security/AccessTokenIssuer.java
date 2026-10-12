package com.centsible.app.security;

import com.centsible.core.auth.Scope;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;

/** Issues short-lived RS256 access tokens for interactive user sessions. */
@Component
public class AccessTokenIssuer {

    public static final String SCOPE_CLAIM = "scope";
    public static final String TOKEN_USE_CLAIM = "token_use";
    public static final String SESSION_TOKEN_USE = "session";

    private final JwtEncoder encoder;
    private final TokenProperties properties;
    private final Clock clock;

    public AccessTokenIssuer(JwtEncoder encoder, TokenProperties properties, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
    }

    /** A signed-in user holds every scope; narrower scope sets are for PATs and agents. */
    public IssuedAccessToken issueSessionToken(UUID userId) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(SCOPE_CLAIM, Scope.format(EnumSet.allOf(Scope.class)))
                .claim(TOKEN_USE_CLAIM, SESSION_TOKEN_USE)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedAccessToken(value, expiresAt);
    }

    public record IssuedAccessToken(String value, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedAccessToken[value=<redacted>, expiresAt=" + expiresAt + "]";
        }
    }
}
