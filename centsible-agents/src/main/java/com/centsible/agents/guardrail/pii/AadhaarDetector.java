package com.centsible.agents.guardrail.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Aadhaar numbers: 12 digits, first digit 2–9, optionally grouped 4-4-4 with a consistent space
 * or dash, and Verhoeff-valid. Verhoeff-invalid 12-digit numbers are left alone.
 */
public final class AadhaarDetector implements PiiDetector {

    private static final Pattern CANDIDATE =
            Pattern.compile("(?<!\\d)[2-9]\\d{3}([ -]?)\\d{4}\\1\\d{4}(?!\\d)");

    @Override
    public PiiType type() {
        return PiiType.AADHAAR;
    }

    @Override
    public List<PiiFinding> find(String text) {
        List<PiiFinding> findings = new ArrayList<>();
        Matcher m = CANDIDATE.matcher(text);
        while (m.find()) {
            String digits = NumberContext.digitsOnly(m.group());
            if (Checksums.verhoeffValid(digits) && !NumberContext.looksLikeAmount(text, m.start(), m.end())) {
                findings.add(new PiiFinding(PiiType.AADHAAR, m.start(), m.end()));
            }
        }
        return findings;
    }
}
