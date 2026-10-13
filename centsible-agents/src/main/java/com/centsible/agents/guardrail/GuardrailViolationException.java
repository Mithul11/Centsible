package com.centsible.agents.guardrail;

/** A guardrail refused to let a request or reply through. The request fails closed. */
public class GuardrailViolationException extends RuntimeException {

    public GuardrailViolationException(String message) {
        super(message);
    }
}
