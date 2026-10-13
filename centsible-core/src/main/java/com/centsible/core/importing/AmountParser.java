package com.centsible.core.importing;

import com.centsible.core.ledger.LedgerLimits;
import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses rupee amounts as people and Indian banks write them: {@code 1,00,000.50} (lakh grouping),
 * {@code 100,000.50} (international grouping), {@code 100000}, optionally prefixed by {@code ₹}, {@code Rs},
 * {@code Rs.} or {@code INR}. Grouping must be consistent ({@code 1,2,3} is rejected), at most two decimal
 * places, and the value must be positive and below {@link LedgerLimits#MAX_REQUEST_AMOUNT}. Never floating point.
 */
public final class AmountParser {

    private static final Pattern AMOUNT = Pattern.compile(
            "^(?:(?:₹|rs\\.?|inr)\\s*)?"
                    + "(?<int>\\d{1,2}(?:,\\d{2})*,\\d{3}|\\d{1,3}(?:,\\d{3})+|\\d+)"
                    + "(?:\\.(?<frac>\\d{1,2}))?$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private AmountParser() {
    }

    /** The amount, or empty when the text is not a well-formed positive rupee amount within limits. */
    public static Optional<Money> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = AMOUNT.matcher(text.strip());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String digits = matcher.group("int").replace(",", "");
        if (digits.length() > LedgerLimits.MAX_REQUEST_AMOUNT_INTEGER_DIGITS + 4) {
            return Optional.empty();
        }
        String frac = matcher.group("frac");
        BigDecimal value = new BigDecimal(frac == null ? digits : digits + "." + frac);
        if (value.signum() <= 0 || value.compareTo(LedgerLimits.MAX_REQUEST_AMOUNT) >= 0) {
            return Optional.empty();
        }
        return Optional.of(Money.inr(value));
    }
}
