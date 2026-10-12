package com.centsible.app.security;

import com.centsible.core.auth.Scope;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Issues tokens with the real RS256 encoder/decoder from {@link JwtKeyConfig}; no Spring context needed. */
class AccessTokenIssuerTest {

    private static final TokenProperties PROPERTIES = new TokenProperties(
            "centsible", Duration.ofMinutes(15), Duration.ofDays(30), null, null, true);

    private final JwtKeyConfig keyConfig = new JwtKeyConfig();
    private final KeyPair keyPair = keyConfig.jwtSigningKeyPair(PROPERTIES, new DefaultResourceLoader());
    private final JwtEncoder encoder = encoder(keyPair);
    private final JwtDecoder decoder = keyConfig.jwtDecoder(keyPair, PROPERTIES);

    @Test
    void issues_rs256_session_token_with_all_scopes_and_exact_expiry() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        UUID userId = UUID.randomUUID();
        AccessTokenIssuer issuer = new AccessTokenIssuer(encoder, PROPERTIES, Clock.fixed(now, ZoneOffset.UTC));

        AccessTokenIssuer.IssuedAccessToken issued = issuer.issueSessionToken(userId);
        Jwt jwt = decoder.decode(issued.value());

        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256").containsKey("kid");
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("centsible");
        assertThat(jwt.getId()).isNotBlank();
        assertThat(jwt.getIssuedAt()).isEqualTo(now);
        assertThat(jwt.getExpiresAt()).isEqualTo(now.plus(Duration.ofMinutes(15)));
        assertThat(issued.expiresAt()).isEqualTo(now.plus(Duration.ofMinutes(15)));
        assertThat(Scope.parse(jwt.getClaimAsString(AccessTokenIssuer.SCOPE_CLAIM)))
                .isEqualTo(EnumSet.allOf(Scope.class));
        assertThat(jwt.getClaimAsString(AccessTokenIssuer.TOKEN_USE_CLAIM)).isEqualTo("session");
    }

    @Test
    void each_token_gets_a_unique_jti() {
        AccessTokenIssuer issuer = new AccessTokenIssuer(encoder, PROPERTIES, Clock.systemUTC());
        UUID userId = UUID.randomUUID();

        String first = decoder.decode(issuer.issueSessionToken(userId).value()).getId();
        String second = decoder.decode(issuer.issueSessionToken(userId).value()).getId();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void decoder_rejects_expired_token() {
        Instant oneHourAgo = Instant.now().minus(Duration.ofHours(1));
        AccessTokenIssuer issuer = new AccessTokenIssuer(encoder, PROPERTIES, Clock.fixed(oneHourAgo, ZoneOffset.UTC));
        String expired = issuer.issueSessionToken(UUID.randomUUID()).value();

        assertThatThrownBy(() -> decoder.decode(expired))
                .isInstanceOf(JwtValidationException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void decoder_rejects_token_from_another_issuer() {
        TokenProperties otherIssuer = new TokenProperties(
                "someone-else", Duration.ofMinutes(15), Duration.ofDays(30), null, null, true);
        String token = new AccessTokenIssuer(encoder, otherIssuer, Clock.systemUTC())
                .issueSessionToken(UUID.randomUUID()).value();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void decoder_rejects_token_signed_with_another_key() {
        KeyPair otherKey = keyConfig.jwtSigningKeyPair(PROPERTIES, new DefaultResourceLoader());
        String forged = new AccessTokenIssuer(encoder(otherKey), PROPERTIES, Clock.systemUTC())
                .issueSessionToken(UUID.randomUUID()).value();

        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void refuses_to_start_without_keys_when_ephemeral_keys_are_disallowed() {
        TokenProperties production = new TokenProperties(
                "centsible", Duration.ofMinutes(15), Duration.ofDays(30), "", "", false);

        assertThatThrownBy(() -> keyConfig.jwtSigningKeyPair(production, new DefaultResourceLoader()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT signing keys are not configured");
    }

    private JwtEncoder encoder(KeyPair keys) {
        try {
            return keyConfig.jwtEncoder(keys);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
