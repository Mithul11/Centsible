package com.centsible.core.deals;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads INR prices from the strings a search API returns ("₹1,23,456.00", "Rs. 999", "from ₹499", "INR 2,499/-").
 * Parsing never guesses: other currencies, ranges, several numbers or anything else unparseable give empty.
 * Only used to compare watched prices; prices shown to the user are the API's own strings.
 */
public final class PriceParser {

    public static final int MAX_PRICE_TEXT = 40;
    private static final BigDecimal MAX = new BigDecimal("1000000000");

    private static final String NUMBER = "([0-9]{1,3}(?:,[0-9]{2,3})+|[0-9]+)(\\.[0-9]{1,2})?";
    private static final String CURRENCY = "(?:₹|rs\\.?|inr)";
    private static final Pattern FULL = Pattern.compile("(?:(?:from|starting at|starts at|starting from|only|now|"
            + "at|price:?|mrp:?|offer price:?|deal price:?)\\s*)?" + CURRENCY + "?\\s*" + NUMBER
            + "\\s*(?:/-)?(?:\\s*onwards)?");
    private static final Pattern IN_TEXT = Pattern.compile("(?i)(?:₹|\\brs\\.?|\\binr)\\s?" + NUMBER + "(?:\\s?/-)?");
    private static final Pattern FOREIGN = Pattern.compile("[$€£¥]|\\b(usd|eur|gbp|aed)\\b");

    private PriceParser() {
    }

    /** The price in rupees, or empty when the text is not exactly one INR price. */
    public static Optional<BigDecimal> parse(String text) {
        if (text == null || text.isBlank() || text.length() > MAX_PRICE_TEXT) {
            return Optional.empty();
        }
        String s = text.strip().toLowerCase(Locale.ROOT).replace('\u00a0', ' ');
        if (FOREIGN.matcher(s).find()) {
            return Optional.empty();
        }
        Matcher m = FULL.matcher(s);
        if (!m.matches()) {
            return Optional.empty();
        }
        return toAmount(m.group(1), m.group(2));
    }

    /**
     * The first INR price written in free text (e.g. a search snippet), returned verbatim as the source wrote it,
     * or empty. Requires a currency marker so model numbers and dates are never taken for prices.
     */
    public static Optional<String> findPriceText(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        Matcher m = IN_TEXT.matcher(text);
        while (m.find()) {
            if (toAmount(m.group(1), m.group(2)).isPresent()) {
                return Optional.of(m.group().strip());
            }
        }
        return Optional.empty();
    }

    private static Optional<BigDecimal> toAmount(String whole, String fraction) {
        try {
            BigDecimal value = new BigDecimal(whole.replace(",", "") + (fraction == null ? "" : fraction));
            if (value.signum() <= 0 || value.compareTo(MAX) >= 0) {
                return Optional.empty();
            }
            return Optional.of(value);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
