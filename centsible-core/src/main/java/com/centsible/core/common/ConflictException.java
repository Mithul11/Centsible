package com.centsible.core.common;

/** The request conflicts with the current state (for example, reversing a transaction twice). */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
