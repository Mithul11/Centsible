package com.centsible.agents.guardrail.pii;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Runs every detector and resolves overlaps deterministically.
 *
 * <ol>
 *   <li>Secret findings (OTP, CVV, password) are merged into removal spans. Any other finding that
 *       overlaps a removal span is absorbed into it, so no fragment of a secret or of a partly
 *       overlapping identifier survives.</li>
 *   <li>Remaining placeholder findings are accepted greedily by {@link PiiType} declaration order
 *       (e.g. CARD before ACCOUNT, ACCOUNT before PHONE), then earliest start, then longest span.
 *       A finding that overlaps an already accepted one is dropped.</li>
 * </ol>
 * The result is sorted by start offset and contains no overlapping findings.
 */
public final class PiiScanner {

    private final List<PiiDetector> detectors;

    public PiiScanner(List<PiiDetector> detectors) {
        this.detectors = List.copyOf(detectors);
    }

    /** Scanner with every built-in detector. */
    public static PiiScanner defaultScanner() {
        return new PiiScanner(List.of(
                new OtpDetector(), new CvvDetector(), new PasswordDetector(),
                new EmailDetector(), new UpiIdDetector(), new CardNumberDetector(),
                new AadhaarDetector(), new PanDetector(), new IfscDetector(),
                new BankAccountDetector(), new PhoneNumberDetector()));
    }

    public List<PiiFinding> scan(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<PiiFinding> secrets = new ArrayList<>();
        List<PiiFinding> others = new ArrayList<>();
        for (PiiDetector detector : detectors) {
            for (PiiFinding f : detector.find(text)) {
                (f.type().isRemoved() ? secrets : others).add(f);
            }
        }
        List<PiiFinding> removals = mergeRemovals(secrets, others);
        List<PiiFinding> accepted = new ArrayList<>(removals);
        others.stream()
                .filter(f -> removals.stream().noneMatch(f::overlaps))
                .sorted(Comparator.comparing(PiiFinding::type)
                        .thenComparingInt(PiiFinding::start)
                        .thenComparing(Comparator.comparingInt(PiiFinding::length).reversed()))
                .forEach(f -> {
                    if (accepted.stream().noneMatch(f::overlaps)) {
                        accepted.add(f);
                    }
                });
        accepted.sort(Comparator.comparingInt(PiiFinding::start));
        return List.copyOf(accepted);
    }

    /**
     * Unions overlapping secret spans (and any identifier overlapping them) into removal spans.
     * The merged span keeps the highest-priority secret type for audit counting.
     */
    private static List<PiiFinding> mergeRemovals(List<PiiFinding> secrets, List<PiiFinding> others) {
        if (secrets.isEmpty()) {
            return List.of();
        }
        List<PiiFinding> all = new ArrayList<>(secrets);
        all.addAll(others);
        all.sort(Comparator.comparingInt(PiiFinding::start));
        List<PiiFinding> merged = new ArrayList<>();
        for (PiiFinding secret : secrets.stream().sorted(Comparator.comparingInt(PiiFinding::start)).toList()) {
            PiiFinding span = secret;
            boolean grown = true;
            while (grown) {
                grown = false;
                for (PiiFinding f : all) {
                    if (f.overlaps(span) && (f.start() < span.start() || f.end() > span.end())) {
                        PiiType type = f.type().isRemoved() && f.type().compareTo(span.type()) < 0 ? f.type() : span.type();
                        span = new PiiFinding(type, Math.min(span.start(), f.start()), Math.max(span.end(), f.end()));
                        grown = true;
                    }
                }
            }
            // Growth runs to a fixpoint over the same findings, so an overlapping earlier span is
            // contained in this one; replace it.
            PiiFinding current = span;
            merged.removeIf(existing -> existing.overlaps(current));
            merged.add(current);
        }
        return merged;
    }
}
