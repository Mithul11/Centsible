package com.centsible.agents.guardrail.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Payment card numbers: 13–19 digits, either contiguous or grouped with spaces/dashes
 * (4-4-4-x or Amex-style 4-6-5), and Luhn-valid. Luhn-invalid digit runs are left alone.
 */
public final class CardNumberDetector implements PiiDetector {

    private static final Pattern CANDIDATE = Pattern.compile(
            "(?<!\\d)(?:\\d{4}[ -]\\d{4}[ -]\\d{4}[ -]\\d{1,7}|\\d{4}[ -]\\d{6}[ -]\\d{4,5}|\\d{13,19})(?!\\d)");

    @Override
    public PiiType type() {
        return PiiType.CARD;
    }

    @Override
    public List<PiiFinding> find(String text) {
        List<PiiFinding> findings = new ArrayList<>();
        Matcher m = CANDIDATE.matcher(text);
        while (m.find()) {
            String digits = NumberContext.digitsOnly(m.group());
            if (digits.length() >= 13 && digits.length() <= 19
                    && Checksums.luhnValid(digits)
                    && !NumberContext.looksLikeAmount(text, m.start(), m.end())) {
                findings.add(new PiiFinding(PiiType.CARD, m.start(), m.end()));
            }
        }
        return findings;
    }
}
