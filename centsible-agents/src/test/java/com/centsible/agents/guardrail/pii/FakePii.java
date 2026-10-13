package com.centsible.agents.guardrail.pii;

/**
 * Generates fake identifiers that pass (or deliberately fail) their checksums, so guardrail tests
 * never contain real card or Aadhaar numbers.
 *
 * <p>How: take a made-up payload (all but the last digit) and append the check digit computed by
 * {@link Checksums#luhnCheckDigit} or {@link Checksums#verhoeffCheckDigit}. The "invalid" variants
 * use the same payload with the check digit shifted by one ({@code (d + 1) % 10}); a single-digit
 * change always breaks both Luhn and Verhoeff, so these are guaranteed to fail validation.
 */
public final class FakePii {

    private FakePii() {
    }

    /** Luhn-valid number: {@code payload} plus its Luhn check digit. */
    public static String luhnValid(String payload) {
        return payload + Checksums.luhnCheckDigit(payload);
    }

    public static String luhnInvalid(String payload) {
        return payload + (Checksums.luhnCheckDigit(payload) + 1) % 10;
    }

    /** Verhoeff-valid number: {@code payload} plus its Verhoeff check digit. */
    public static String verhoeffValid(String payload) {
        return payload + Checksums.verhoeffCheckDigit(payload);
    }

    public static String verhoeffInvalid(String payload) {
        return payload + (Checksums.verhoeffCheckDigit(payload) + 1) % 10;
    }

    /** A fake 16-digit card (test BIN 400000). */
    public static String card16() {
        return luhnValid("400000123456789");
    }

    /** A fake 12-digit Aadhaar starting with 2. */
    public static String aadhaar() {
        return verhoeffValid("23456789012");
    }

    /** Groups digits 4-4-4-... with the given separator. */
    public static String grouped(String digits, String separator) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && i % 4 == 0) {
                sb.append(separator);
            }
            sb.append(digits.charAt(i));
        }
        return sb.toString();
    }
}
