package com.centsible.core.money;

import java.util.Comparator;
import java.util.Currency;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Currencies an account may be opened in. Adding a currency is a one-line change to {@link #ALL}; each entry
 * must have between 0 and {@link Money#SCALE} minor-unit digits, which {@link Money} enforces anyway.
 *
 * <p>INR is the product's currency. USD is kept because the ledger already supports a per-currency EXTERNAL
 * counterpart and the domain tests cover a USD travel-card account.
 */
public final class SupportedCurrencies {

    /** The single source of truth for supported account currencies. */
    public static final Set<Currency> ALL = Set.of(Money.INR, Currency.getInstance("USD"));

    private SupportedCurrencies() {
    }

    public static boolean isSupported(Currency currency) {
        return currency != null && ALL.contains(currency);
    }

    /** Sorted codes for error messages, e.g. {@code "INR, USD"}. */
    public static String codes() {
        return ALL.stream().map(Currency::getCurrencyCode).sorted(Comparator.naturalOrder())
                .collect(Collectors.joining(", "));
    }
}
