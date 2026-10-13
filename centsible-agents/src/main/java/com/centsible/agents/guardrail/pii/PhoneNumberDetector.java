package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/**
 * Indian mobile numbers: 10 digits starting 6–9, optionally prefixed by {@code +91}, {@code 0091},
 * {@code 91} or a trunk {@code 0}, with an optional space/dash after the prefix and after the
 * 5th digit ({@code +91 98765 43210}). Numbers written as amounts ({@code ₹9876543210}) are skipped.
 */
public final class PhoneNumberDetector extends RegexDetector {

    private static final Pattern PHONE = Pattern.compile(
            "(?<![\\d+])(?:(?:\\+91|0091|91)[ -]?|0)?[6-9]\\d{4}[ -]?\\d{5}(?!\\d)");

    public PhoneNumberDetector() {
        super(PiiType.PHONE, PHONE, 0);
    }

    @Override
    boolean accept(String text, int start, int end) {
        return !NumberContext.looksLikeAmount(text, start, end);
    }
}
