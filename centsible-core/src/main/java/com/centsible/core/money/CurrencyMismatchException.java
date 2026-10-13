package com.centsible.core.money;

import java.util.Currency;

/** Thrown when amounts in different currencies are added, subtracted or compared. */
public class CurrencyMismatchException extends IllegalArgumentException {

    public CurrencyMismatchException(Currency left, Currency right) {
        super("Currency mismatch: " + left.getCurrencyCode() + " vs " + right.getCurrencyCode() + ".");
    }
}
