package com.centsible.core.deals;

import com.centsible.core.common.DomainValidationException;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A product search query that is safe to send to an external search API. The only way to build one is
 * {@link #of(String)}, and every {@link DealSearchClient} takes a {@code DealQuery}, so unchecked text can never reach
 * a search provider.
 *
 * <p>Allow-list rules (a query that breaks one is rejected, never silently rewritten, so the caller sees why):
 * <ul>
 *   <li>2 to {@value #MAX_LENGTH} characters after collapsing whitespace, with at least one letter;</li>
 *   <li>only letters, digits, spaces and {@code - . , ' & + / ( ) :};
 *       so no {@code @} (emails), {@code [ ]} (masked-PII placeholders), {@code ₹ $ #} or {@code %};</li>
 *   <li>no run of 5 or more digits (account, card, phone and PIN-code fragments, prices like 50000), and no digit
 *       groups with separators such as {@code 1,299} or {@code 98765 43210};</li>
 *   <li>no money words or price limits ({@code rs}, {@code inr}, {@code rupees}, {@code lakh}, {@code crore},
 *       {@code 50k}, {@code under 999}, {@code budget}, {@code salary}, {@code balance} ...);</li>
 *   <li>no personal or account words ({@code my}, {@code account}, {@code credit card}, {@code upi}, {@code pan},
 *       {@code aadhaar}, {@code otp}, {@code phone number}, {@code email}, {@code ifsc} ...).</li>
 * </ul>
 * Model names with short numbers ("55 inch 4K TV", "iPhone 15 128GB", "RTX 4060") are allowed.
 */
public final class DealQuery {

    public static final int MAX_LENGTH = 100;

    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{N} .,'&+/():-]+");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern LONG_DIGITS = Pattern.compile("\\d{5,}");
    private static final Pattern GROUPED_DIGITS = Pattern.compile("\\d[,.\\s-]\\d{2,3}(?:[,.\\s-]\\d{2,3})+|\\d{1,3},\\d{2,3}");
    private static final Pattern MONEY = Pattern.compile("\\b(rs|inr|rupees?|lakhs?|lacs?|crores?|cr|"
            + "budget|salary|balance|emi|emis|loan|loans|income|afford|affordable|savings?)\\b"
            + "|\\b\\d{2,3}(\\.\\d+)?\\s*k\\b"
            + "|\\b(under|below|less than|upto|up to|within|max|maximum|at most|cheaper than|around)\\s*\\d");
    private static final Pattern PERSONAL = Pattern.compile("\\b(my|mine|me|i|account|acct|a/c|"
            + "credit card|debit card|card number|upi|vpa|pan|aadhaar|aadhar|otp|cvv|pin code|pincode|password|"
            + "phone number|mobile number|email|e-mail|ifsc|address)\\b");

    private final String value;

    private DealQuery(String value) {
        this.value = value;
    }

    /** Validates and normalises (trim, collapse whitespace). Throws {@link DomainValidationException} if rejected. */
    public static DealQuery of(String raw) {
        String reason = rejectionReason(raw);
        if (reason != null) {
            throw new DomainValidationException("The search query was rejected: " + reason
                    + ". Use only a short product description without personal data, prices or budgets.");
        }
        return new DealQuery(normalise(raw));
    }

    /** Null when the query is acceptable, otherwise a short reason without echoing the query. */
    public static String rejectionReason(String raw) {
        if (raw == null) {
            return "it is empty";
        }
        String q = normalise(raw);
        if (q.length() < 2) {
            return "it is empty";
        }
        if (q.length() > MAX_LENGTH) {
            return "it is longer than " + MAX_LENGTH + " characters";
        }
        if (!ALLOWED.matcher(q).matches()) {
            return "it contains characters that are not allowed";
        }
        if (!LETTER.matcher(q).find()) {
            return "it has no words";
        }
        if (LONG_DIGITS.matcher(q).find() || GROUPED_DIGITS.matcher(q).find()) {
            return "it contains a long number";
        }
        String lower = q.toLowerCase(Locale.ROOT);
        if (MONEY.matcher(lower).find()) {
            return "it mentions money, prices or budgets";
        }
        if (PERSONAL.matcher(lower).find()) {
            return "it mentions personal or account details";
        }
        return null;
    }

    private static String normalise(String raw) {
        return raw.strip().replaceAll("\\s+", " ");
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof DealQuery other && other.value.equals(value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return value;
    }
}
