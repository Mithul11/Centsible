package com.centsible.agents.guardrail.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One-time passwords: 4–8 digit tokens within 40 characters after an OTP keyword
 * ({@code OTP}, {@code one time password/passcode/pin}, {@code verification code},
 * {@code security code}, {@code auth(entication) code}) on the same line. Every such token in the
 * window is removed (e.g. "OTP for card ending 1234 is 567890" removes both), together with the
 * keyword. The reverse form "567890 is your OTP" is also covered. Generic "code" is deliberately
 * not a keyword, so "PIN code 560001" is not an OTP. Removed, never placeholdered.
 */
public final class OtpDetector extends KeywordWindowDetector {

    private static final String OTP_WORDS =
            "otp|one[\\s-]?time[\\s-]?(?:password|passcode|pin)|verification\\s+code|security\\s+code|auth(?:entication)?\\s+code";
    private static final Pattern KEYWORD = Pattern.compile("(?i)(?<![A-Za-z])(?:" + OTP_WORDS + ")(?![A-Za-z])");
    private static final Pattern TOKEN = Pattern.compile("(?<![A-Za-z0-9])\\d{4,8}(?![A-Za-z0-9])");
    private static final Pattern REVERSE = Pattern.compile(
            "(?i)(?<![A-Za-z0-9,.])\\d{4,8}(?![A-Za-z0-9])\\s+is\\s+(?:your|the)\\s+(?:" + OTP_WORDS + ")(?![A-Za-z])");

    public OtpDetector() {
        super(PiiType.OTP, KEYWORD, TOKEN, 40, true);
    }

    @Override
    List<PiiFinding> extraFindings(String text) {
        List<PiiFinding> findings = new ArrayList<>();
        Matcher m = REVERSE.matcher(text);
        while (m.find()) {
            findings.add(new PiiFinding(PiiType.OTP, m.start(), m.end()));
        }
        return findings;
    }
}
