package com.centsible.agents.guardrail.pii;

import java.util.regex.Pattern;

/**
 * Passwords and PINs: a keyword ({@code password}, {@code passwd}, {@code pwd}, {@code passcode},
 * {@code pin}) followed by an explicit separator ({@code :}, {@code =}, {@code -}, or {@code is})
 * and then one whitespace-free token, e.g. "statement password: ABCD1234", "pwd=hunter2",
 * "UPI PIN is 4321". Trailing sentence punctuation is not part of the value. The keyword,
 * separator and value are removed together, never placeholdered. Requiring a separator keeps
 * phrases like "password reset link" intact; passwords containing spaces are only removed up to the
 * first space.
 */
public final class PasswordDetector extends RegexDetector {

    private static final Pattern PASSWORD = Pattern.compile(
            "(?i)(?<![A-Za-z])(?:password|passwd|pwd|passcode|pin)(?![A-Za-z])"
                    + "\\s*(?:is\\s*:?\\s*|[:=]\\s*|-\\s*)\\S*[^\\s.,;!?]");

    public PasswordDetector() {
        super(PiiType.PASSWORD, PASSWORD, 0);
    }
}
