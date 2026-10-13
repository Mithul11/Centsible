package com.centsible.core.money;

/**
 * An amount, or the result of arithmetic on amounts, does not fit {@code NUMERIC(19,4)} (absolute value must
 * be below 10^15), or a division by zero was attempted. Extends {@link ArithmeticException} so callers that
 * treat it as arithmetic failure still work; the web layer maps it to 400. The message is safe to show.
 */
public class MoneyOutOfRangeException extends ArithmeticException {

    public MoneyOutOfRangeException(String message) {
        super(message);
    }
}
