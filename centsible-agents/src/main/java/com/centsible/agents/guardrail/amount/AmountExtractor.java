package com.centsible.agents.guardrail.amount;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pulls numbers out of text as {@link BigDecimal}, normalising Indian ({@code 1,20,000}) and
 * international ({@code 120,000}) digit grouping. No floating point anywhere.
 */
public final class AmountExtractor {

    /**
     * A money amount in a model reply: a currency marker before the number ({@code ₹}, {@code Rs},
     * {@code Rs.}, {@code INR}) or a unit after it ({@code rupees}, {@code INR}, {@code /-}), with an
     * optional {@code lakh}/{@code crore}/{@code k} multiplier. Bare numbers (counts, years, days)
     * are not amounts.
     */
    private static final Pattern PREFIXED = Pattern.compile(
            "(?i)(?:₹|(?<![A-Za-z])rs\\.?|(?<![A-Za-z])inr)\\s*(-?\\d[\\d,]*(?:\\.\\d+)?)"
                    + "(?:\\s*(lakhs?|lacs?|crores?|cr|k)(?![A-Za-z]))?");
    private static final Pattern SUFFIXED = Pattern.compile(
            "(?i)(?<![\\d,.])(-?\\d[\\d,]*(?:\\.\\d+)?)(?:\\s*(lakhs?|lacs?|crores?|cr|k))?\\s*(?:rupees|inr(?![A-Za-z])|/-)");
    /** Any number in tool output (JSON numbers, formatted strings). */
    private static final Pattern ANY_NUMBER = Pattern.compile("(?<![\\w.])-?\\d[\\d,]*(?:\\.\\d+)?");

    private static final BigDecimal LAKH = new BigDecimal("100000");
    private static final BigDecimal CRORE = new BigDecimal("10000000");
    private static final BigDecimal THOUSAND = new BigDecimal("1000");

    private AmountExtractor() {
    }

    /** Money amounts as written in a reply (currency-marked only), in order of appearance. */
    public static List<BigDecimal> moneyAmounts(String text) {
        List<int[]> spans = new ArrayList<>();
        List<BigDecimal> amounts = new ArrayList<>();
        if (text == null) {
            return amounts;
        }
        for (Pattern p : List.of(PREFIXED, SUFFIXED)) {
            Matcher m = p.matcher(text);
            while (m.find()) {
                int s = m.start(1);
                int e = m.end(1);
                if (spans.stream().anyMatch(span -> s < span[1] && span[0] < e)) {
                    continue;
                }
                BigDecimal value = parse(m.group(1));
                if (value != null) {
                    spans.add(new int[] {s, e});
                    amounts.add(applyMultiplier(value, m.group(2)));
                }
            }
        }
        return amounts;
    }

    /** Every number in the text, e.g. all values in a tool's JSON result. */
    public static List<BigDecimal> allNumbers(String text) {
        List<BigDecimal> numbers = new ArrayList<>();
        if (text == null) {
            return numbers;
        }
        Matcher m = ANY_NUMBER.matcher(text);
        while (m.find()) {
            BigDecimal value = parse(m.group());
            if (value != null) {
                numbers.add(value);
            }
        }
        return numbers;
    }

    /** Parses {@code 1,20,000.50} / {@code 120,000} / {@code -500}; null when not a number. */
    static BigDecimal parse(String raw) {
        String cleaned = raw.replace(",", "");
        if (cleaned.isEmpty() || cleaned.equals("-")) {
            return null;
        }
        try {
            return new BigDecimal(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal applyMultiplier(BigDecimal value, String unit) {
        if (unit == null) {
            return value;
        }
        String u = unit.toLowerCase(Locale.ROOT);
        if (u.startsWith("lakh") || u.startsWith("lac")) {
            return value.multiply(LAKH);
        }
        if (u.startsWith("cr")) {
            return value.multiply(CRORE);
        }
        return value.multiply(THOUSAND);
    }
}
