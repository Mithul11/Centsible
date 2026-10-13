package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/**
 * UPI IDs (VPAs): {@code handle@psp} where the PSP part is a single alphanumeric label with no dot,
 * e.g. {@code ravi.k@okaxis} or {@code 9876543210@ybl}. A dotted domain is an email, not a UPI ID.
 */
public final class UpiIdDetector extends RegexDetector {

    private static final Pattern UPI = Pattern.compile(
            "(?<![A-Za-z0-9._%+-])[A-Za-z0-9._-]{2,256}@[A-Za-z][A-Za-z0-9]{1,63}(?![A-Za-z0-9-])(?!\\.[A-Za-z0-9])");

    public UpiIdDetector() {
        super(PiiType.UPI, UPI, 0);
    }
}
