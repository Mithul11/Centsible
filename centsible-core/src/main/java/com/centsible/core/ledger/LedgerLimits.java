package com.centsible.core.ledger;

import java.math.BigDecimal;

/**
 * Size limits for money entering the ledger.
 *
 * <p>Two layers:
 * <ul>
 *   <li><b>Per-request cap ({@link #MAX_REQUEST_AMOUNT}, exclusive: 10^12, i.e. under 1 lakh crore rupees).</b>
 *       Enforced on every amount accepted over the API (transaction amounts, splits, opening balances and
 *       search bounds). Far above any realistic personal transaction, yet a thousand times below the
 *       NUMERIC(19,4) ceiling of 10^15, so at least 1000 maximum-size writes are needed to approach it.</li>
 *   <li><b>Balance range (absolute value below 10^15, what {@code Money} and NUMERIC(19,4) hold).</b>
 *       Enforced by the services for every posting: a write whose projected balance on any affected account
 *       (including the EXTERNAL counterpart) would leave this range is rejected.</li>
 * </ul>
 */
public final class LedgerLimits {

    /** Integer digits allowed in a request amount; the API amount patterns are built from this. */
    public static final int MAX_REQUEST_AMOUNT_INTEGER_DIGITS = 12;

    /** Exclusive upper bound on the absolute value of any amount accepted over the API: 10^12. */
    public static final BigDecimal MAX_REQUEST_AMOUNT = BigDecimal.TEN.pow(MAX_REQUEST_AMOUNT_INTEGER_DIGITS);

    private LedgerLimits() {
    }
}
