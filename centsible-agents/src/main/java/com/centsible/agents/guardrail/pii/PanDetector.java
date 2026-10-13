package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/**
 * PAN: {@code AAAAA9999A}. The 4th character is the holder-type code and must be one of
 * P (individual), C (company), H (HUF), F (firm), A (AOP), T (trust), B (BOI),
 * L (local authority), J (artificial juridical person), G (government).
 * Matched case-insensitively because users type PANs in lower case too.
 */
public final class PanDetector extends RegexDetector {

    private static final Pattern PAN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])[A-Z]{3}[PCHFATBLJG][A-Z]\\d{4}[A-Z](?![A-Za-z0-9])");

    public PanDetector() {
        super(PiiType.PAN, PAN, 0);
    }
}
