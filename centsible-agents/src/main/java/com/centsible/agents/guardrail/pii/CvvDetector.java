package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/**
 * Card security codes: the first standalone 3–4 digit token within 20 characters after
 * {@code CVV}, {@code CVV2}, {@code CVC}, {@code CVC2}, {@code CVN} or
 * {@code card verification value/code/number} on the same line. The keyword and the code are
 * removed, never placeholdered.
 */
public final class CvvDetector extends KeywordWindowDetector {

    private static final Pattern KEYWORD = Pattern.compile(
            "(?i)(?<![A-Za-z])(?:cvv2?|cvc2?|cvn|card\\s+verification\\s+(?:value|code|number))(?![A-Za-z])");
    private static final Pattern TOKEN = Pattern.compile("(?<![A-Za-z0-9])\\d{3,4}(?![A-Za-z0-9])");

    public CvvDetector() {
        super(PiiType.CVV, KEYWORD, TOKEN, 20, false);
    }
}
