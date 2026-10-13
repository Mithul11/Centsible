package com.centsible.agents.guardrail.pii;

/**
 * Kinds of personal or secret data the guardrails detect.
 *
 * <p>Placeholder types are replaced with a request-scoped placeholder such as {@code [CARD_1]}.
 * Secret types (OTP, password, CVV) are removed from the text entirely and never placeholdered,
 * so there is nothing to map back.
 *
 * <p>Declaration order is the overlap priority: when two findings overlap, the one declared
 * earlier wins. Secrets come first; account numbers beat phone numbers because they are only
 * detected in an explicit account context.
 */
public enum PiiType {
    OTP(Handling.REMOVE),
    CVV(Handling.REMOVE),
    PASSWORD(Handling.REMOVE),
    EMAIL(Handling.PLACEHOLDER),
    UPI(Handling.PLACEHOLDER),
    CARD(Handling.PLACEHOLDER),
    AADHAAR(Handling.PLACEHOLDER),
    PAN(Handling.PLACEHOLDER),
    IFSC(Handling.PLACEHOLDER),
    ACCOUNT(Handling.PLACEHOLDER),
    PHONE(Handling.PLACEHOLDER);

    /** How a finding of this type is treated by the masker. */
    public enum Handling { PLACEHOLDER, REMOVE }

    private final Handling handling;

    PiiType(Handling handling) {
        this.handling = handling;
    }

    public Handling handling() {
        return handling;
    }

    public boolean isRemoved() {
        return handling == Handling.REMOVE;
    }

    /** Placeholder text for the n-th distinct value of this type, e.g. {@code [CARD_1]}. */
    public String placeholder(int n) {
        if (isRemoved()) {
            throw new IllegalStateException(name() + " values are removed, never placeholdered");
        }
        return "[" + name() + "_" + n + "]";
    }
}
