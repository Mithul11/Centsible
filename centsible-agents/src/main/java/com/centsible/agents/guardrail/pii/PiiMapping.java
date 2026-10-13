package com.centsible.agents.guardrail.pii;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Request-scoped placeholder mapping: {@code [CARD_1]} → original value.
 *
 * <p>Lives in memory for one chat request only. It is never persisted, serialised or logged:
 * {@link #toString()} shows counts only, and {@link #clear()} wipes it when the request ends.
 * The same value (after normalisation, e.g. ignoring spaces in a card number) always gets the same
 * placeholder within a request, so the model can refer to it consistently.
 */
public final class PiiMapping {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\[([A-Z]+)_(\\d+)]");

    private final Map<String, String> placeholderByKey = new HashMap<>();
    private final Map<String, String> originalByPlaceholder = new HashMap<>();
    private final Map<PiiType, Integer> counters = new EnumMap<>(PiiType.class);

    /** Returns the placeholder for this value, allocating the next number for its type if new. */
    public synchronized String placeholderFor(PiiType type, String value) {
        String key = type.name() + ':' + normalise(type, value);
        return placeholderByKey.computeIfAbsent(key, k -> {
            int n = counters.merge(type, 1, Integer::sum);
            String placeholder = type.placeholder(n);
            originalByPlaceholder.put(placeholder, value);
            return placeholder;
        });
    }

    /** Number of distinct values placeholdered per type so far. Types and counts only. */
    public synchronized Map<PiiType, Integer> distinctCounts() {
        return Map.copyOf(counters);
    }

    /**
     * Puts original values back in place of known placeholders. Only for showing a reply to the
     * user who owns the data; never feed the result back to the model or a log.
     */
    public synchronized String restore(String text) {
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String original = originalByPlaceholder.get(m.group());
            m.appendReplacement(sb, Matcher.quoteReplacement(original != null ? original : m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public synchronized void clear() {
        placeholderByKey.clear();
        originalByPlaceholder.clear();
        counters.clear();
    }

    private static String normalise(PiiType type, String value) {
        return switch (type) {
            case CARD, AADHAAR, ACCOUNT -> NumberContext.digitsOnly(value);
            case PHONE -> lastTen(NumberContext.digitsOnly(value));
            case PAN, IFSC -> value.toUpperCase(Locale.ROOT);
            case EMAIL, UPI -> value.toLowerCase(Locale.ROOT);
            default -> value;
        };
    }

    private static String lastTen(String digits) {
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }

    @Override
    public synchronized String toString() {
        return "PiiMapping" + counters;
    }
}
