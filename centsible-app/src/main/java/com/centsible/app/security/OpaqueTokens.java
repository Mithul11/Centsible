package com.centsible.app.security;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Generates high-entropy opaque tokens (refresh tokens, personal access tokens) and hashes them
 * for storage. Raw token values are never persisted or logged.
 */
@Component
public class OpaqueTokens {

    private static final int RANDOM_BYTES = 32;

    private final SecureRandom random = new SecureRandom();

    /** Returns {@code prefix} followed by 256 random bits, base64url-encoded without padding. */
    public String generate(String prefix) {
        byte[] bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** SHA-256 hex digest. A plain hash is sufficient because the tokens carry 256 bits of entropy. */
    public String hash(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
