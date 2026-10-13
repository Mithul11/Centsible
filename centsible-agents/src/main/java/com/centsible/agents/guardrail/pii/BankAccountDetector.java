package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/**
 * Bank account numbers, detected only in an account context so that ordinary numbers are not
 * masked.
 *
 * <p>Heuristic: an account keyword ({@code a/c}, {@code acct}, {@code account}, {@code acc no},
 * {@code ac no}, case-insensitive, as a whole word) followed, on the same line and within 25
 * non-digit characters, by a 9–18 digit run. Only that first digit run is masked; the keyword stays.
 * The run is skipped when it is written as an amount ({@code account balance ₹123456789}) or is
 * part of a larger grouped/decimal number. Partially masked forms like {@code XX1234} are not
 * matched (too short to identify an account).
 */
public final class BankAccountDetector extends RegexDetector {

    private static final Pattern ACCOUNT = Pattern.compile(
            "(?i)(?<![A-Za-z])(?:a/c|acct|accounts?|acc\\.?\\s*(?:no|number|num|#)|ac\\.?\\s*(?:no|number|num|#))"
                    + "(?![A-Za-z])[^\\d\\n]{0,25}?(\\d{9,18})(?!\\d)");

    public BankAccountDetector() {
        super(PiiType.ACCOUNT, ACCOUNT, 1);
    }

    @Override
    boolean accept(String text, int start, int end) {
        return !NumberContext.looksLikeAmount(text, start, end);
    }
}
