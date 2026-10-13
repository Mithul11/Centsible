package com.centsible.agents.guardrail.pii;

import java.util.Map;

/**
 * Masked text plus a summary of what was masked or removed, as {@code type → number of findings}.
 * The summary holds types and counts only, so it is safe to log and audit.
 */
public record MaskResult(String text, Map<PiiType, Integer> counts) {

    public MaskResult {
        counts = Map.copyOf(counts);
    }

    public boolean changed() {
        return !counts.isEmpty();
    }

    public int count(PiiType type) {
        return counts.getOrDefault(type, 0);
    }
}
