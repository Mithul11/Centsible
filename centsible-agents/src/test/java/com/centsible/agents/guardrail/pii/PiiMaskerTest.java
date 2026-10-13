package com.centsible.agents.guardrail.pii;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PiiMaskerTest {

    private final PiiMasker masker = PiiMasker.withDefaultDetectors();

    @Test
    void masksMixedTextWithEveryPlaceholderType() {
        String card = FakePii.grouped(FakePii.card16(), " ");
        String aadhaar = FakePii.grouped(FakePii.aadhaar(), " ");
        String text = "Hi, I'm Ravi (ravi.k@example.com, +91 98765 43210). Card " + card
                + ", PAN ABCPE1234F, Aadhaar " + aadhaar + ", IFSC ABCD0123456, a/c 123456789012,"
                + " UPI ravi.k@okaxis. OTP 482913 expires soon.";

        MaskResult result = masker.mask(text);

        assertThat(result.text()).isEqualTo("Hi, I'm Ravi ([EMAIL_1], [PHONE_1]). Card [CARD_1], PAN [PAN_1],"
                + " Aadhaar [AADHAAR_1], IFSC [IFSC_1], a/c [ACCOUNT_1], UPI [UPI_1]. expires soon.");
        assertThat(result.counts()).isEqualTo(Map.of(
                PiiType.EMAIL, 1, PiiType.PHONE, 1, PiiType.CARD, 1, PiiType.PAN, 1, PiiType.AADHAAR, 1,
                PiiType.IFSC, 1, PiiType.ACCOUNT, 1, PiiType.UPI, 1, PiiType.OTP, 1));
    }

    @Test
    void leavesAmountsDatesAndInvalidChecksumsUntouched() {
        String text = "Paid ₹1,20,000 on 15/01/2025 and Rs. 45000 on 2025-01-15 at 10:30;"
                + " balance INR 98,765.43, refund ₹9876543210, total 1,23,45,678.90."
                + " Ref " + FakePii.luhnInvalid("400000123456789")
                + " and " + FakePii.verhoeffInvalid("23456789012") + ".";

        MaskResult result = masker.mask(text);

        assertThat(result.text()).isEqualTo(text);
        assertThat(result.changed()).isFalse();
    }

    @Test
    void cardBeatsAccountAndAccountBeatsPhone() {
        String card = FakePii.card16();
        assertThat(masker.mask("a/c " + card).text()).isEqualTo("a/c [CARD_1]");
        assertThat(masker.mask("a/c 9876543210").text()).isEqualTo("a/c [ACCOUNT_1]");
        assertThat(masker.mask("call 9876543210").text()).isEqualTo("call [PHONE_1]");
        assertThat(masker.mask("pay 9876543210@ybl").text()).isEqualTo("pay [UPI_1]");
    }

    @Test
    void removesSecretsEntirelyWithoutPlaceholders() {
        MaskResult result = masker.mask("Your OTP is 482913. CVV: 123 and statement password: ABCD1234 ok");

        assertThat(result.text()).isEqualTo("Your . and statement ok");
        assertThat(result.counts()).isEqualTo(Map.of(PiiType.OTP, 1, PiiType.CVV, 1, PiiType.PASSWORD, 1));
        assertThat(result.text()).doesNotContain("482913", "123", "ABCD1234", "[OTP", "[CVV", "[PASSWORD");
    }

    @Test
    void secretSpanAbsorbsOverlappingIdentifiers() {
        MaskResult result = masker.mask("Use OTP for a/c 123456789012 is 4321 now");

        assertThat(result.text()).isEqualTo("Use now");
        assertThat(result.counts()).isEqualTo(Map.of(PiiType.OTP, 1));
    }

    @Test
    void numbersPlaceholdersPerTypeAndReusesThemForTheSameValue() {
        String first = FakePii.card16();
        String second = FakePii.luhnValid("510510510510510");
        PiiMapping mapping = new PiiMapping();

        MaskResult result = masker.mask("A " + first + ", B " + second + ", again "
                + FakePii.grouped(first, "-") + ", PAN ABCPE1234F and abcpe1234f", mapping);

        assertThat(result.text()).isEqualTo("A [CARD_1], B [CARD_2], again [CARD_1], PAN [PAN_1] and [PAN_1]");
        assertThat(result.counts()).isEqualTo(Map.of(PiiType.CARD, 3, PiiType.PAN, 2));
        assertThat(mapping.distinctCounts()).isEqualTo(Map.of(PiiType.CARD, 2, PiiType.PAN, 1));
    }

    @Test
    void sharesPlaceholdersAcrossMessagesInOneRequest() {
        PiiMapping mapping = new PiiMapping();
        assertThat(masker.mask("call +91 98765 43210", mapping).text()).isEqualTo("call [PHONE_1]");
        assertThat(masker.mask("or 9876543210, or 7012345678", mapping).text())
                .isEqualTo("or [PHONE_1], or [PHONE_2]");
    }

    @Test
    void maskingIsIdempotent() {
        PiiMapping mapping = new PiiMapping();
        String text = "a/c 123456789012 and account 987654321098, card " + FakePii.card16()
                + ", mail a@b.in, password: x1, OTP 1234 then more, CVV 999.";
        MaskResult once = masker.mask(text, mapping);
        MaskResult twice = masker.mask(once.text(), mapping);

        assertThat(twice.text()).isEqualTo(once.text());
        assertThat(twice.changed()).isFalse();
    }

    @Test
    void mappingRestoresOriginalsAndNeverPrintsValues() {
        PiiMapping mapping = new PiiMapping();
        MaskResult result = masker.mask("PAN ABCPE1234F", mapping);

        assertThat(mapping.restore(result.text() + " [CARD_9]")).isEqualTo("PAN ABCPE1234F [CARD_9]");
        assertThat(mapping.toString()).doesNotContain("ABCPE1234F").contains("PAN=1");
        mapping.clear();
        assertThat(mapping.restore(result.text())).isEqualTo("PAN [PAN_1]");
    }

    @Test
    void handlesNullAndEmpty() {
        assertThat(masker.mask(null).text()).isEmpty();
        assertThat(masker.mask("").changed()).isFalse();
    }
}
