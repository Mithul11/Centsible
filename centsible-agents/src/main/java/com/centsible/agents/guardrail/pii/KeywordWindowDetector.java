package com.centsible.agents.guardrail.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Secret detector: a keyword followed, on the same line and within {@code window} characters, by
 * one or more standalone digit tokens. The finding spans from the keyword to the last secret token,
 * so removal leaves no keyword behind to re-trigger on a second pass (masking stays idempotent).
 * Tokens written as amounts or fragments of larger numbers are not treated as secrets.
 */
abstract class KeywordWindowDetector implements PiiDetector {

    private final PiiType type;
    private final Pattern keyword;
    private final Pattern token;
    private final int window;
    private final boolean allTokensInWindow;

    KeywordWindowDetector(PiiType type, Pattern keyword, Pattern token, int window, boolean allTokensInWindow) {
        this.type = type;
        this.keyword = keyword;
        this.token = token;
        this.window = window;
        this.allTokensInWindow = allTokensInWindow;
    }

    @Override
    public final PiiType type() {
        return type;
    }

    @Override
    public List<PiiFinding> find(String text) {
        List<PiiFinding> findings = new ArrayList<>();
        Matcher kw = keyword.matcher(text);
        while (kw.find()) {
            int regionEnd = lineEnd(text, kw.end(), Math.min(text.length(), kw.end() + window));
            int lastTokenEnd = -1;
            Matcher t = token.matcher(text).region(kw.end(), regionEnd);
            t.useTransparentBounds(true).useAnchoringBounds(false);
            while (t.find()) {
                if (!NumberContext.looksLikeAmount(text, t.start(), t.end())) {
                    lastTokenEnd = t.end();
                    if (!allTokensInWindow) {
                        break;
                    }
                }
            }
            if (lastTokenEnd > 0) {
                findings.add(new PiiFinding(type, kw.start(), lastTokenEnd));
            }
        }
        findings.addAll(extraFindings(text));
        return findings;
    }

    /** Additional patterns (e.g. the value written before the keyword). */
    List<PiiFinding> extraFindings(String text) {
        return List.of();
    }

    private static int lineEnd(String text, int from, int limit) {
        int newline = text.indexOf('\n', from);
        return newline >= 0 && newline < limit ? newline : limit;
    }
}
