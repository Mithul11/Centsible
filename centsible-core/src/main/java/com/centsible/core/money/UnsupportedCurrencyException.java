package com.centsible.core.money;

import java.util.Currency;

/**
 * The currency cannot be held by {@link Money} (its minor unit is undefined or finer than four decimal places,
 * e.g. XAU, XXX, XDR) or is not in {@link SupportedCurrencies#ALL}. The web layer maps it to 400.
 */
public class UnsupportedCurrencyException extends IllegalArgumentException {

    public UnsupportedCurrencyException(Currency currency) {
        super("Unsupported currency: " + currency.getCurrencyCode() + ".");
    }
}
