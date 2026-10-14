package com.centsible.core.proposal;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.ledger.LedgerLimits;
import com.centsible.core.money.Money;

import java.math.BigDecimal;

/** Amounts in proposal payloads: INR, positive, whole paise, below the per-request cap. Kept as plain strings. */
public final class ProposalAmounts {

    private ProposalAmounts() {
    }

    /** Parses and validates; returns the canonical plain string (e.g. {@code "1500.00"}). */
    public static String require(String amount, String field) {
        return parse(amount, field).toPlainString();
    }

    public static Money parse(String amount, String field) {
        if (amount == null || amount.isBlank()) {
            throw new DomainValidationException(field + " is required.");
        }
        BigDecimal value;
        try {
            value = new BigDecimal(amount.strip());
        } catch (NumberFormatException e) {
            throw new DomainValidationException(field + " must be a plain decimal amount.");
        }
        if (value.signum() <= 0) {
            throw new DomainValidationException(field + " must be positive.");
        }
        if (value.stripTrailingZeros().scale() > 2) {
            throw new DomainValidationException(field + " must be a whole number of paise.");
        }
        if (value.compareTo(LedgerLimits.MAX_REQUEST_AMOUNT) >= 0) {
            throw new DomainValidationException(field + " is too large.");
        }
        return Money.inr(value);
    }
}
