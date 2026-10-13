package com.centsible.core.importing;

import com.centsible.core.money.Money;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class AmountParserTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', textBlock = """
            60             | 60.00
            1,200          | 1200.00
            1,00,000       | 100000.00
            12,34,567.89   | 1234567.89
            100,000.5      | 100000.50
            ₹ 499          | 499.00
            ₹1,499.00      | 1499.00
            Rs.250         | 250.00
            rs 250         | 250.00
            INR 75         | 75.00
            999999999999.99| 999999999999.99
            """)
    void parses_indian_and_international_grouping(String text, String expected) {
        assertThat(AmountParser.parse(text)).contains(Money.inr(expected));
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"", "abc", "1,2,3", "10,00", "1,000,00", "100,00,000,0", "0", "0.00", "-5", "1.234",
            "1e5", "12a", "1000000000000", "$5", "1,00,000,000"})
    void rejects_malformed_or_out_of_range(String text) {
        assertThat(AmountParser.parse(text)).isEmpty();
    }
}
