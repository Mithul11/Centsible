package com.centsible.core.deals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class DealUrlsAndPricesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "https://www.amazon.in/dp/B0X?tag=aff-21&utm_source=g&utm_medium=cpc | https://www.amazon.in/dp/B0X",
            "https://www.flipkart.com/p/itm1?pid=TV1&affid=abc&gclid=1           | https://www.flipkart.com/p/itm1?pid=TV1",
            "HTTPS://Shop.Example.COM:443/a/b?x=1#reviews                        | https://shop.example.com/a/b?x=1",
            "https://www.croma.com                                               | https://www.croma.com/",
            "https://m.example.in/p?fbclid=z&ref=home&size=XL                     | https://m.example.in/p?size=XL"})
    void keepsHttpsAndDropsTracking(String raw, String expected) {
        assertThat(DealUrls.normalise(raw)).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://www.amazon.in/dp/B0X", "javascript:alert(1)", "ftp://example.com/x",
            "https://user:pw@example.com/x", "https://example.com:8443/x", "https://localhost/x", "not a url",
            "https:///nohost", "data:text/html,hi"})
    void rejectsAnythingButPlainHttps(String raw) {
        assertThat(DealUrls.normalise(raw)).isEmpty();
    }

    @Test
    void rejectsOverlongUrlsAndNull() {
        assertThat(DealUrls.normalise(null)).isEmpty();
        assertThat(DealUrls.normalise("https://example.com/" + "a".repeat(600))).isEmpty();
    }

    @Test
    void storeIsTheDomain() {
        assertThat(DealUrls.storeOf("https://www.amazon.in/dp/B0X")).isEqualTo("amazon.in");
        assertThat(DealUrls.storeOf("https://m.example.in/p")).isEqualTo("example.in");
        assertThat(DealUrls.storeOf("https://shop.croma.com/p")).isEqualTo("shop.croma.com");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "₹1,23,456.00 | 123456.00",
            "Rs. 999      | 999",
            "from ₹499    | 499",
            "INR 2,499/-  | 2499",
            "₹ 41,499     | 41499",
            "rs.45,990    | 45990",
            "MRP: ₹1,299.5 | 1299.5",
            "12999        | 12999",
            "₹49,999 onwards | 49999"})
    void parsesIndianPrices(String text, String expected) {
        assertThat(PriceParser.parse(text)).hasValueSatisfying(v ->
                assertThat(v).isEqualByComparingTo(new BigDecimal(expected)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"garbage", "", "  ", "$499", "USD 20", "€30", "₹499 - ₹999", "₹0", "-₹500", "₹1.2.3",
            "call 9876543210 now", "₹99,99,99,99,999", "₹12.345", "50% off"})
    void rejectsUnparseable(String text) {
        assertThat(PriceParser.parse(text)).isEmpty();
    }

    @Test
    void findsAPriceWrittenInTextVerbatim() {
        assertThat(PriceParser.findPriceText("Deal price ₹42,990 today, was ₹49,990")).contains("₹42,990");
        assertThat(PriceParser.findPriceText("Now at Rs. 1,299/- only")).contains("Rs. 1,299/-");
        assertThat(PriceParser.findPriceText("Model 2024, 55 inch, 4 stars")).isEqualTo(Optional.empty());
        assertThat(PriceParser.findPriceText(null)).isEmpty();
    }
}
