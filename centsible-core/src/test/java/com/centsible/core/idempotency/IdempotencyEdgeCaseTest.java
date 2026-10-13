package com.centsible.core.idempotency;

import com.centsible.core.common.DomainValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Boundary cases for {@link IdempotencyKey} and {@link RequestFingerprint}. */
class IdempotencyEdgeCaseTest {

    @ParameterizedTest
    @ValueSource(strings = {" ", "   ", " leading", "trailing ", "tab\there", "new\nline", "nul\u0000", "del\u007F",
            "nbsp ", "emoji😀"})
    void keys_with_whitespace_control_or_non_ascii_characters_are_rejected(String value) {
        assertThatThrownBy(() -> IdempotencyKey.of(value))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void the_first_and_last_visible_ascii_characters_are_allowed() {
        assertThat(IdempotencyKey.of("!").value()).isEqualTo("!");
        assertThat(IdempotencyKey.of("~").value()).isEqualTo("~");
        assertThat(IdempotencyKey.of("a").value()).isEqualTo("a");
    }

    @Test
    void a_null_key_is_rejected() {
        assertThatThrownBy(() -> IdempotencyKey.of(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void keys_are_case_sensitive_values() {
        assertThat(IdempotencyKey.of("Key-1")).isNotEqualTo(IdempotencyKey.of("key-1"));
        assertThat(IdempotencyKey.of("key-1")).isEqualTo(IdempotencyKey.of("key-1")).hasToString("key-1");
    }

    @Test
    void the_length_limit_counts_characters_at_the_boundary() {
        assertThat(IdempotencyKey.of("k".repeat(IdempotencyKey.MAX_LENGTH)).value()).hasSize(255);
        assertThatThrownBy(() -> IdempotencyKey.of("k".repeat(IdempotencyKey.MAX_LENGTH + 1)))
                .isInstanceOf(DomainValidationException.class)
                .hasMessage("Idempotency-Key must be 1 to 255 characters.");
    }

    @Test
    void fingerprint_distinguishes_a_list_from_its_joined_text() {
        assertThat(RequestFingerprint.of(List.of("a", "b"))).isNotEqualTo(RequestFingerprint.of(List.of("a,b")));
        assertThat(RequestFingerprint.of(List.of("a"))).isNotEqualTo(RequestFingerprint.of("[1:a]"));
        assertThat(RequestFingerprint.of(List.of("a"), "b")).isNotEqualTo(RequestFingerprint.of(List.of("a", "b")));
    }

    @Test
    void fingerprint_distinguishes_empty_null_and_the_text_null() {
        assertThat(RequestFingerprint.of(List.of())).isNotEqualTo(RequestFingerprint.of((Object) null));
        assertThat(RequestFingerprint.of(Arrays.asList((String) null)))
                .isNotEqualTo(RequestFingerprint.of(List.of("null")));
        assertThat(RequestFingerprint.of("")).isNotEqualTo(RequestFingerprint.of((Object) null));
    }

    @Test
    void fingerprint_depends_on_field_order_and_nesting() {
        assertThat(RequestFingerprint.of("a", "b")).isNotEqualTo(RequestFingerprint.of("b", "a"));
        assertThat(RequestFingerprint.of(List.of(List.of("a"), List.of("b"))))
                .isNotEqualTo(RequestFingerprint.of(List.of(List.of("a", "b"))));
        assertThat(RequestFingerprint.of(List.of("a", "b"))).isNotEqualTo(RequestFingerprint.of(List.of("b", "a")));
    }

    @Test
    void fingerprint_is_lower_case_hex_sha_256() {
        // SHA-256 of the empty field list (the empty string).
        assertThat(RequestFingerprint.of())
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }
}
