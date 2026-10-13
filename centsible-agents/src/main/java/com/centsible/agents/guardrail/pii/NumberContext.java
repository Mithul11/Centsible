package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/**
 * Guards that keep the numeric detectors off money amounts and fragments of larger numbers.
 * Amounts like {@code ₹1,20,000}, {@code Rs. 45000} or {@code 1234.50} must survive masking.
 */
final class NumberContext {

    /** A currency marker immediately before a number (optionally separated by whitespace). */
    private static final Pattern CURRENCY_BEFORE =
            Pattern.compile("(?i)(?:₹|(?<![A-Za-z])rs\\.?|(?<![A-Za-z])inr)\\s*$");
    private static final int LOOK_BEHIND = 8;

    private NumberContext() {
    }

    /** True when the number starting at {@code start} is written as an amount, e.g. {@code ₹ 98765}. */
    static boolean precededByCurrency(String text, int start) {
        int from = Math.max(0, start - LOOK_BEHIND);
        return CURRENCY_BEFORE.matcher(text.substring(from, start)).find();
    }

    /**
     * True when {@code [start, end)} is part of a bigger number such as {@code 1,23,45,678} or
     * {@code 98765.43}: a digit group joined by a comma or decimal point on either side.
     */
    static boolean partOfLargerNumber(String text, int start, int end) {
        boolean joinedBefore = start >= 2
                && isJoiner(text.charAt(start - 1)) && Character.isDigit(text.charAt(start - 2));
        boolean joinedAfter = end + 1 < text.length()
                && isJoiner(text.charAt(end)) && Character.isDigit(text.charAt(end + 1));
        return joinedBefore || joinedAfter;
    }

    /** Combined guard: true when a numeric candidate looks like an amount or number fragment. */
    static boolean looksLikeAmount(String text, int start, int end) {
        return precededByCurrency(text, start) || partOfLargerNumber(text, start, end);
    }

    static String digitsOnly(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean isJoiner(char c) {
        return c == ',' || c == '.';
    }
}
