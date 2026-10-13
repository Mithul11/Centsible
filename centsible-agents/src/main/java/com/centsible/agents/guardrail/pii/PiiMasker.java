package com.centsible.agents.guardrail.pii;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Replaces PII with request-scoped placeholders ({@code [CARD_1]}, {@code [PAN_1]}, ...) and removes
 * secrets (OTP, CVV, password) entirely.
 *
 * <p>Masking is idempotent: placeholders never match a detector, and secrets are removed together
 * with their keyword, so masking already-masked text returns it unchanged.
 */
public final class PiiMasker {

    private final PiiScanner scanner;

    public PiiMasker(PiiScanner scanner) {
        this.scanner = scanner;
    }

    public static PiiMasker withDefaultDetectors() {
        return new PiiMasker(PiiScanner.defaultScanner());
    }

    /** Masks {@code text}, allocating placeholders in {@code mapping} (shared across one request). */
    public MaskResult mask(String text, PiiMapping mapping) {
        if (text == null || text.isEmpty()) {
            return new MaskResult(text == null ? "" : text, Map.of());
        }
        List<PiiFinding> findings = scanner.scan(text);
        if (findings.isEmpty()) {
            return new MaskResult(text, Map.of());
        }
        Map<PiiType, Integer> counts = new EnumMap<>(PiiType.class);
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        for (PiiFinding f : findings) {
            out.append(text, cursor, f.start());
            if (f.type().isRemoved()) {
                // Avoid leaving a double space where the secret was.
                if (endsWithSpace(out) && f.end() < text.length() && text.charAt(f.end()) == ' ') {
                    out.setLength(out.length() - 1);
                }
            } else {
                out.append(mapping.placeholderFor(f.type(), f.value(text)));
            }
            counts.merge(f.type(), 1, Integer::sum);
            cursor = f.end();
        }
        out.append(text, cursor, text.length());
        return new MaskResult(out.toString(), counts);
    }

    /** Convenience for one-off masking with a fresh mapping. */
    public MaskResult mask(String text) {
        return mask(text, new PiiMapping());
    }

    private static boolean endsWithSpace(StringBuilder sb) {
        return !sb.isEmpty() && sb.charAt(sb.length() - 1) == ' ';
    }
}
