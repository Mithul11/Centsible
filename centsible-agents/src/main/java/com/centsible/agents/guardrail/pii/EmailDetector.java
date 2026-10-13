package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/** Email addresses: local part, {@code @}, a dotted domain ending in a 2+ letter TLD. */
public final class EmailDetector extends RegexDetector {

    private static final Pattern EMAIL = Pattern.compile(
            "(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}(?![A-Za-z0-9-])");

    public EmailDetector() {
        super(PiiType.EMAIL, EMAIL, 0);
    }
}
