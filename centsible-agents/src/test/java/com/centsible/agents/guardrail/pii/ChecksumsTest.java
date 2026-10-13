package com.centsible.agents.guardrail.pii;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChecksumsTest {

    @Test
    void luhnMatchesThePublishedExample() {
        assertThat(Checksums.luhnCheckDigit("7992739871")).isEqualTo(3);
        assertThat(Checksums.luhnValid("79927398713")).isTrue();
        assertThat(Checksums.luhnValid("79927398710")).isFalse();
        assertThat(Checksums.luhnValid("4111111111111111")).isTrue();
    }

    @Test
    void verhoeffMatchesThePublishedExample() {
        assertThat(Checksums.verhoeffCheckDigit("236")).isEqualTo(3);
        assertThat(Checksums.verhoeffValid("2363")).isTrue();
        assertThat(Checksums.verhoeffValid("2364")).isFalse();
    }

    @Test
    void generatedFakesPassAndShiftedCheckDigitsFail() {
        for (String payload : new String[] {"400000123456789", "510510510510510", "3782822463100"}) {
            assertThat(Checksums.luhnValid(FakePii.luhnValid(payload))).isTrue();
            assertThat(Checksums.luhnValid(FakePii.luhnInvalid(payload))).isFalse();
        }
        for (String payload : new String[] {"23456789012", "98765432101", "50000000000"}) {
            assertThat(Checksums.verhoeffValid(FakePii.verhoeffValid(payload))).isTrue();
            assertThat(Checksums.verhoeffValid(FakePii.verhoeffInvalid(payload))).isFalse();
        }
    }

    @Test
    void rejectsNonDigits() {
        assertThatThrownBy(() -> Checksums.luhnValid("4111-1111")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Checksums.verhoeffValid("")).isInstanceOf(IllegalArgumentException.class);
    }
}
