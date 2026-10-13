package com.centsible.core.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.stream.Collectors;

/**
 * SHA-256 over a canonical form of a request, so a retried key can be checked against the original
 * request. Callers pass the request's fields in a fixed order; amounts must already be canonical
 * (for example {@code Money.toPlainString()}) so that {@code 10.0} and {@code 10.00} match.
 */
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    public static String of(Object... fields) {
        return sha256Hex(Arrays.stream(fields).map(RequestFingerprint::canonical).collect(Collectors.joining(",")));
    }

    /** Length-prefixed so that field boundaries cannot be forged by the field contents. */
    private static String canonical(Object field) {
        if (field == null) {
            return "null";
        }
        if (field instanceof Collection<?> collection) {
            return collection.stream().map(RequestFingerprint::canonical).collect(Collectors.joining(",", "[", "]"));
        }
        String text = field.toString();
        return text.length() + ":" + text;
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
