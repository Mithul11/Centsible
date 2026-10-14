package com.centsible.core.deals;

import com.centsible.core.common.DomainValidationException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DealQueryTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "55 inch 4K smart TV            | 55 inch 4K smart TV",
            "  Sony   WH-1000XM5 headphones | Sony WH-1000XM5 headphones",
            "iPhone 15 128GB                | iPhone 15 128GB",
            "RTX 4060 graphics card         | RTX 4060 graphics card",
            "Prestige 5 L pressure cooker   | Prestige 5 L pressure cooker",
            "Levi's 511 jeans (slim)        | Levi's 511 jeans (slim)",
            "running shoes best price       | running shoes best price"})
    void acceptsProductDescriptions(String raw, String expected) {
        assertThat(DealQuery.of(raw).value()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "a",
            "1234",
            "TV for user@example.com",
            "Pixel 9 for [PHONE_1]",
            "Pixel 9 9876543210",
            "Pixel 9 98765 43210",
            "Pixel 9 987 654 3210",
            "card 4111111111111111",
            "TV under 50000",
            "TV under 999",
            "TV below 40k",
            "laptop 1,299",
            "laptop 1,00,000",
            "laptop ₹45000",
            "laptop Rs 45",
            "laptop 45 INR",
            "laptop 2 lakh",
            "laptop within my budget",
            "phone for my salary",
            "ABCPE1234F pan card holder",
            "TV near my address",
            "send OTP",
            "TV; DROP TABLE",
            "TV <script>",
            "100% cotton shirt"})
    void rejectsPersonalDataAmountsAndOddCharacters(String raw) {
        assertThat(DealQuery.rejectionReason(raw)).isNotNull();
        assertThatThrownBy(() -> DealQuery.of(raw)).isInstanceOf(DomainValidationException.class)
                .hasMessageNotContaining(raw.length() < 6 ? "\u0000" : raw);
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 101})
    void capsTheLength(int length) {
        String raw = "a".repeat(length);
        assertThat(DealQuery.rejectionReason(raw) == null).isEqualTo(length <= DealQuery.MAX_LENGTH);
    }
}
