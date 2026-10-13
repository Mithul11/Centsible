package com.centsible.core.categorization;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Derives the rule pattern a category correction should create: the first meaningful word of the description,
 * skipping payment-rail noise (UPI, NEFT, POS...), numbers, UPI handles and reference-like tokens.
 * {@code "UPI/600000000001/SWIGGY/swiggy.demo@okdemo"} gives {@code "SWIGGY"}.
 */
public final class MerchantKeys {

    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}@.]+");
    private static final Pattern HAS_DIGIT = Pattern.compile(".*\\d.*");

    private static final Set<String> NOISE = Set.of("UPI", "NEFT", "IMPS", "RTGS", "ACH", "NACH", "ECS", "POS",
            "ATM", "WDL", "DR", "CR", "CRED", "DEBIT", "CREDIT", "TO", "FROM", "BY", "FOR", "THE", "TRF", "TRANSFER",
            "REF", "PAYMENT", "PAID", "TXN", "P2P", "P2M", "MB", "IB", "INB", "ONLINE", "DEMO", "BIL", "BILL", "PVT",
            "LTD", "INDIA", "AND", "OF", "VIA", "COLLECT", "REQUEST", "REV", "REFUND", "INTL");

    private MerchantKeys() {
    }

    /** The merchant word in upper case, or null when the description has none. */
    public static String of(String description) {
        if (description == null) {
            return null;
        }
        for (String token : SEPARATORS.split(description.toUpperCase(Locale.ROOT))) {
            String word = token.replaceAll("^[.]+|[.]+$", "");
            if (word.length() < 3 || word.contains("@") || NOISE.contains(word) || HAS_DIGIT.matcher(word).matches()) {
                continue;
            }
            return word.length() > 60 ? word.substring(0, 60) : word;
        }
        return null;
    }
}
