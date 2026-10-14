package com.centsible.app.gmail;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/**
 * AES-256-GCM encryption of OAuth refresh tokens at rest. The key comes from the environment, never the database.
 * The user id is bound as associated data, so a ciphertext copied to another user's row does not decrypt.
 * Output is {@code iv (12 bytes) || ciphertext+tag}. Errors never include the token or the key.
 */
public class TokenCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public TokenCipher(String base64Key) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key == null ? "" : base64Key.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("centsible.gmail.token-encryption-key must be base64.");
        }
        if (raw.length != 32) {
            throw new IllegalStateException("centsible.gmail.token-encryption-key must decode to 32 bytes.");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    public byte[] encrypt(UUID userId, String token) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(userId));
            byte[] sealed = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Token encryption failed.");
        }
    }

    public String decrypt(UUID userId, byte[] stored) {
        try {
            if (stored == null || stored.length <= IV_BYTES) {
                throw new GeneralSecurityException();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES));
            cipher.updateAAD(aad(userId));
            return new String(cipher.doFinal(stored, IV_BYTES, stored.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Stored token could not be decrypted.");
        }
    }

    private static byte[] aad(UUID userId) {
        return ("gmail-refresh-token:" + userId).getBytes(StandardCharsets.UTF_8);
    }
}
