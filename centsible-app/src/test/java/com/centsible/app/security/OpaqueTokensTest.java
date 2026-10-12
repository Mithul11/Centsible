package com.centsible.app.security;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OpaqueTokensTest {

    private final OpaqueTokens tokens = new OpaqueTokens();

    @Test
    void generates_prefixed_base64url_token_carrying_256_bits() {
        String token = tokens.generate("cts_rt_");

        assertThat(token).startsWith("cts_rt_");
        // 32 random bytes, base64url without padding = 43 characters.
        assertThat(token.substring("cts_rt_".length())).hasSize(43).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void generated_tokens_do_not_repeat() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            assertThat(seen.add(tokens.generate("p_"))).isTrue();
        }
    }

    @Test
    void hash_is_lowercase_sha256_hex_of_utf8_bytes() {
        // FIPS 180-2 test vector for "abc".
        assertThat(tokens.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void hash_is_deterministic_and_fits_the_64_char_column() {
        String raw = tokens.generate("cts_pat_");

        assertThat(tokens.hash(raw)).isEqualTo(tokens.hash(raw)).hasSize(64).doesNotContain(raw);
        assertThat(tokens.hash(raw)).isNotEqualTo(tokens.hash(raw + "x"));
    }
}
