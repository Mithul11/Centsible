package com.centsible.agents.guardrail.pii;

import java.util.List;

/** Finds one kind of PII in plain text. Pure Java, deterministic, no model calls. */
public interface PiiDetector {

    PiiType type();

    /** All candidate findings, possibly overlapping findings of other detectors. */
    List<PiiFinding> find(String text);
}
