package com.centsible.agents.guardrail.pii;

import java.util.Objects;

/**
 * A detected span {@code [start, end)} in the scanned text.
 *
 * <p>{@link #toString()} deliberately omits the matched value so a finding can never leak PII into
 * a log line by accident. Read the value with {@link #value(CharSequence)} against the source text.
 */
public record PiiFinding(PiiType type, int start, int end) {

    public PiiFinding {
        Objects.requireNonNull(type, "type");
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("Invalid span [" + start + ", " + end + ")");
        }
    }

    public String value(CharSequence source) {
        return source.subSequence(start, end).toString();
    }

    public int length() {
        return end - start;
    }

    public boolean overlaps(PiiFinding other) {
        return start < other.end && other.start < end;
    }

    @Override
    public String toString() {
        return "PiiFinding[" + type + " @" + start + ".." + end + "]";
    }
}
