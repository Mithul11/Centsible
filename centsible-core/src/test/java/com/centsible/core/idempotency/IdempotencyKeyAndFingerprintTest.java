package com.centsible.core.idempotency;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyKeyAndFingerprintTest {

    @Test
    void accepts_uuids_and_visible_ascii() {
        assertThat(IdempotencyKey.of("3f1c7a1e-6b7d-4c39-9a52-7a9b0f6f2d11").value()).hasSize(36);
        assertThat(IdempotencyKey.of("x".repeat(255)).value()).hasSize(255);
    }

    @Test
    void rejects_empty_long_or_non_ascii_keys() {
        assertThatThrownBy(() -> IdempotencyKey.of("")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> IdempotencyKey.of("x".repeat(256))).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> IdempotencyKey.of("has space")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> IdempotencyKey.of("résumé")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void fingerprint_is_stable_and_scale_insensitive_via_canonical_amounts() {
        String a = RequestFingerprint.of("EXPENSE", Money.inr("10.0").toPlainString(), null, List.of("food"));
        String b = RequestFingerprint.of("EXPENSE", Money.inr("10.00").toPlainString(), null, List.of("food"));
        assertThat(a).isEqualTo(b).hasSize(64);
    }

    @Test
    void fingerprint_distinguishes_field_boundaries_and_null() {
        assertThat(RequestFingerprint.of("ab", "c")).isNotEqualTo(RequestFingerprint.of("a", "bc"));
        assertThat(RequestFingerprint.of((Object) null)).isNotEqualTo(RequestFingerprint.of("null"));
        assertThat(RequestFingerprint.of("10.00")).isNotEqualTo(RequestFingerprint.of("10.01"));
    }
}
