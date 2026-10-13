package com.centsible.core.importing;

import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boundaries of {@link AmountParser} not covered by {@link AmountParserTest}: currency prefixes in every spelling,
 * lakh/crore grouping up to the 10^12 cap, the smallest paise, and text banks put next to amounts (Dr/Cr suffixes,
 * signs, brackets) that must never be read as an amount.
 */
class AmountParserEdgeCaseTest {

    @ParameterizedTest(name = "[{0}] -> {1}")
    @CsvSource(delimiter = '|', textBlock = """
            ₹1,00,000.50          | 100000.50
            Rs. 1,00,000.50       | 100000.50
            RS.1,00,000           | 100000.00
            INR1,00,000.5         | 100000.50
            inr 5                 | 5.00
            ₹ 0.01                | 0.01
            0.1                   | 0.10
            '  60  '              | 60.00
            10,000                | 10000.00
            1,00,00,000           | 10000000.00
            1,23,45,678.90        | 12345678.90
            9,99,99,99,99,999.99  | 999999999999.99
            999,999,999,999.99    | 999999999999.99
            999999999999          | 999999999999.00
            """)
    void parses_prefixes_grouping_and_the_largest_amount_below_the_cap(String text, String expected) {
        Money parsed = AmountParser.parse(text).orElseThrow();

        assertThat(parsed.toBigDecimal()).isEqualByComparingTo(new BigDecimal(expected));
        assertThat(parsed.currency()).isEqualTo(Money.INR);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {
            // Direction markers belong in their own column; an amount cell carrying one is malformed.
            "60 Dr", "60.00 CR", "60Dr", "60 INR", "60/-",
            // Signs and accounting brackets: amounts are unsigned, direction is separate.
            "-60.00", "60-", "(60.00)", "+60", "- 60",
            // Zero, and more than two decimals (paise is the smallest unit on a statement).
            "₹0", "Rs. 0.00", "0.001", "60.001", "60.0000", "60.00001",
            // The 10^12 cap in every grouping style, and absurdly long digit strings.
            "1000000000000", "1,000,000,000,000", "10,00,00,00,00,000", "99999999999999999",
            // Broken grouping or punctuation.
            ".50", "60.", "6 0", "1,,000", ",100", "100,", "1, 000", "₹₹60", "Rs60.5.5", "1.000,50",
            // Non-ASCII digits are not accepted as rupee amounts.
            "६०", "٦٠"})
    void rejects_text_that_is_not_a_plain_positive_amount(String text) {
        assertThat(AmountParser.parse(text)).isEmpty();
    }

    @Test
    void null_and_huge_inputs_are_rejected_without_error() {
        assertThat(AmountParser.parse(null)).isEmpty();
        assertThat(AmountParser.parse("1" + "0".repeat(5_000))).isEmpty();
        assertThat(AmountParser.parse("1" + ",000".repeat(2_000))).isEmpty();
    }
}
