package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/** IFSC: 4 bank letters, a literal {@code 0}, then 6 alphanumerics (branch), e.g. {@code HDFC0001234}. */
public final class IfscDetector extends RegexDetector {

    private static final Pattern IFSC =
            Pattern.compile("(?i)(?<![A-Za-z0-9])[A-Z]{4}0[A-Z0-9]{6}(?![A-Za-z0-9])");

    public IfscDetector() {
        super(PiiType.IFSC, IFSC, 0);
    }
}
