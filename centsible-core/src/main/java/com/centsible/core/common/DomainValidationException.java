package com.centsible.core.common;

/** A request breaks a domain rule (for example, splits that do not add up). The message is safe to show. */
public class DomainValidationException extends RuntimeException {

    public DomainValidationException(String message) {
        super(message);
    }
}
