package com.centsible.core.money;

/**
 * An amount or an argument to a money operation is malformed: not a decimal, more than four decimal places
 * without an explicit rounding mode, or invalid allocation ratios. Extends {@link IllegalArgumentException};
 * the web layer maps it to 400. The message is safe to show.
 */
public class InvalidAmountException extends IllegalArgumentException {

    public InvalidAmountException(String message) {
        super(message);
    }

    public InvalidAmountException(String message, Throwable cause) {
        super(message, cause);
    }
}
