package com.centsible.core.money;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.Objects;

/**
 * An immutable amount of money in one currency.
 *
 * <p>The amount is always held at {@link #SCALE} (4) decimal places, matching the {@code NUMERIC(19,4)}
 * money columns. Creating a {@code Money} from a value with more decimal places fails unless a
 * {@link RoundingMode} is passed explicitly; every operation that can lose precision (multiplying by a
 * fraction, dividing) also takes an explicit rounding mode. Use {@link #CALCULATION_ROUNDING}
 * ({@code HALF_EVEN}) for calculations; round for display only at the edge.
 *
 * <p>Equality is by value: {@code 10.0 INR} equals {@code 10.00 INR}, and {@link #hashCode()} agrees.
 * Arithmetic and comparison across currencies throw {@link CurrencyMismatchException}. Results outside
 * {@code NUMERIC(19,4)} throw {@link MoneyOutOfRangeException}, malformed input throws
 * {@link InvalidAmountException}, and currencies without a 0..4 digit minor unit throw
 * {@link UnsupportedCurrencyException}; all of them are safe to show and map to HTTP 400.
 */
public final class Money implements Comparable<Money> {

    /** Decimal places stored for every amount; matches {@code NUMERIC(19,4)}. */
    public static final int SCALE = 4;

    public static final Currency INR = Currency.getInstance("INR");

    /** Rounding for calculations. Display rounding is chosen at the edge. */
    public static final RoundingMode CALCULATION_ROUNDING = RoundingMode.HALF_EVEN;

    /** {@code NUMERIC(19,4)} leaves 15 integer digits, so absolute values must stay below 10^15. */
    private static final BigDecimal LIMIT = BigDecimal.TEN.pow(15);

    private final BigDecimal amount;
    private final Currency currency;

    private Money(BigDecimal amountAtScale, Currency currency) {
        if (amountAtScale.abs().compareTo(LIMIT) >= 0) {
            throw new MoneyOutOfRangeException("Amount is outside the supported range of NUMERIC(19,4).");
        }
        this.amount = amountAtScale;
        this.currency = currency;
    }

    /**
     * Whether {@code amount} can be held exactly: at most four non-zero decimal places and an absolute value
     * below 10^15. Use it to check a computed total (e.g. a projected balance) before wrapping it.
     */
    public static boolean fits(BigDecimal amount) {
        return amount != null
                && amount.abs().compareTo(LIMIT) < 0
                && Math.max(amount.stripTrailingZeros().scale(), 0) <= SCALE;
    }

    // ---------------------------------------------------------------- factories

    /**
     * Exact conversion. Fails if {@code amount} has more than four decimal places that are not zeros;
     * use {@link #of(BigDecimal, Currency, RoundingMode)} to round explicitly instead.
     */
    public static Money of(BigDecimal amount, Currency currency) {
        Objects.requireNonNull(amount, "amount");
        requireSupported(currency);
        BigDecimal scaled;
        try {
            scaled = amount.setScale(SCALE, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new InvalidAmountException(
                    "Amount has more than " + SCALE + " decimal places; pass a RoundingMode to round it.", e);
        }
        return new Money(scaled, currency);
    }

    /** Rounds {@code amount} to four decimal places with the given mode. */
    public static Money of(BigDecimal amount, Currency currency, RoundingMode rounding) {
        Objects.requireNonNull(amount, "amount");
        requireSupported(currency);
        Objects.requireNonNull(rounding, "rounding");
        return new Money(amount.setScale(SCALE, rounding), currency);
    }

    /** Parses a plain decimal string such as {@code "1234.50"} exactly. */
    public static Money of(String amount, Currency currency) {
        Objects.requireNonNull(amount, "amount");
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(amount.trim());
        } catch (NumberFormatException e) {
            throw new InvalidAmountException("Not a decimal amount: " + amount, e);
        }
        return of(parsed, currency);
    }

    public static Money inr(String amount) {
        return of(amount, INR);
    }

    public static Money inr(BigDecimal amount) {
        return of(amount, INR);
    }

    /** An amount given in the currency's minor unit, e.g. paise for INR: {@code ofMinor(1050, INR)} is 10.50. */
    public static Money ofMinor(long minorUnits, Currency currency) {
        return of(BigDecimal.valueOf(minorUnits, minorDigits(currency)), currency);
    }

    public static Money zero(Currency currency) {
        return new Money(BigDecimal.ZERO.setScale(SCALE, RoundingMode.UNNECESSARY), requireSupported(currency));
    }

    public static Money zeroInr() {
        return zero(INR);
    }

    /** Sums amounts that must all be in {@code currency}; an empty input sums to zero. */
    public static Money sum(Iterable<Money> amounts, Currency currency) {
        Money total = zero(currency);
        for (Money money : amounts) {
            total = total.plus(money);
        }
        return total;
    }

    // ---------------------------------------------------------------- arithmetic

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    public Money negate() {
        return new Money(amount.negate(), currency);
    }

    public Money abs() {
        return signum() < 0 ? negate() : this;
    }

    /** Exact: an integer multiple never needs rounding. */
    public Money times(long multiplier) {
        return new Money(amount.multiply(BigDecimal.valueOf(multiplier)), currency);
    }

    /** Multiplies by a factor (e.g. a rate) and rounds the product to four decimal places. */
    public Money times(BigDecimal factor, RoundingMode rounding) {
        Objects.requireNonNull(factor, "factor");
        Objects.requireNonNull(rounding, "rounding");
        return new Money(amount.multiply(factor).setScale(SCALE, rounding), currency);
    }

    public Money dividedBy(long divisor, RoundingMode rounding) {
        return dividedBy(BigDecimal.valueOf(divisor), rounding);
    }

    public Money dividedBy(BigDecimal divisor, RoundingMode rounding) {
        Objects.requireNonNull(divisor, "divisor");
        Objects.requireNonNull(rounding, "rounding");
        if (divisor.signum() == 0) {
            throw new MoneyOutOfRangeException("Division by zero.");
        }
        return new Money(amount.divide(divisor, SCALE, rounding), currency);
    }

    /** Rounds to the currency's minor unit (paise for INR), keeping four-decimal storage scale. */
    public Money roundedToMinorUnit(RoundingMode rounding) {
        Objects.requireNonNull(rounding, "rounding");
        return new Money(amount.setScale(minorDigits(currency), rounding).setScale(SCALE, RoundingMode.UNNECESSARY),
                currency);
    }

    /**
     * Splits this amount into {@code parts} shares that differ by at most one minor unit and sum exactly
     * to this amount. Remainder units go to the earliest shares: 100.00 / 3 is 33.34, 33.33, 33.33.
     */
    public List<Money> allocate(int parts) {
        if (parts <= 0) {
            throw new InvalidAmountException("parts must be positive.");
        }
        long[] ratios = new long[parts];
        java.util.Arrays.fill(ratios, 1L);
        return allocate(ratios);
    }

    /**
     * Splits this amount in proportion to {@code ratios}, in whole minor units, so the shares sum exactly
     * to this amount. Each share is first rounded towards zero; leftover minor units are then handed out
     * one at a time to the earliest shares with a non-zero ratio. The amount must be a whole number of
     * minor units (round it first with {@link #roundedToMinorUnit(RoundingMode)} if not).
     */
    public List<Money> allocate(long... ratios) {
        Objects.requireNonNull(ratios, "ratios");
        if (ratios.length == 0) {
            throw new InvalidAmountException("At least one ratio is required.");
        }
        BigInteger ratioTotal = BigInteger.ZERO;
        for (long ratio : ratios) {
            if (ratio < 0) {
                throw new InvalidAmountException("Ratios must not be negative.");
            }
            ratioTotal = ratioTotal.add(BigInteger.valueOf(ratio));
        }
        if (ratioTotal.signum() == 0) {
            throw new InvalidAmountException("At least one ratio must be positive.");
        }

        int minorDigits = minorDigits(currency);
        BigInteger units;
        try {
            units = amount.movePointRight(minorDigits).toBigIntegerExact();
        } catch (ArithmeticException e) {
            throw new InvalidAmountException("Only whole minor units can be allocated; round the amount first.", e);
        }
        BigInteger magnitude = units.abs();

        BigInteger[] shares = new BigInteger[ratios.length];
        BigInteger allocated = BigInteger.ZERO;
        for (int i = 0; i < ratios.length; i++) {
            shares[i] = magnitude.multiply(BigInteger.valueOf(ratios[i])).divide(ratioTotal);
            allocated = allocated.add(shares[i]);
        }
        BigInteger remainder = magnitude.subtract(allocated);
        for (int i = 0; remainder.signum() > 0; i = (i + 1) % ratios.length) {
            if (ratios[i] > 0) {
                shares[i] = shares[i].add(BigInteger.ONE);
                remainder = remainder.subtract(BigInteger.ONE);
            }
        }

        List<Money> result = new ArrayList<>(ratios.length);
        for (BigInteger share : shares) {
            BigInteger signed = units.signum() < 0 ? share.negate() : share;
            result.add(of(new BigDecimal(signed, minorDigits), currency));
        }
        return Collections.unmodifiableList(result);
    }

    // ---------------------------------------------------------------- comparison

    public int signum() {
        return amount.signum();
    }

    public boolean isZero() {
        return amount.signum() == 0;
    }

    public boolean isPositive() {
        return amount.signum() > 0;
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    public boolean isGreaterThan(Money other) {
        return compareTo(other) > 0;
    }

    public boolean isGreaterThanOrEqualTo(Money other) {
        return compareTo(other) >= 0;
    }

    public boolean isLessThan(Money other) {
        return compareTo(other) < 0;
    }

    public boolean isLessThanOrEqualTo(Money other) {
        return compareTo(other) <= 0;
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return amount.compareTo(other.amount);
    }

    // ---------------------------------------------------------------- accessors

    public Currency currency() {
        return currency;
    }

    /** The amount at four decimal places, for persistence and serialization boundaries. */
    public BigDecimal toBigDecimal() {
        return amount;
    }

    /**
     * Lossless plain string with at least the currency's minor-unit digits and no needless trailing
     * zeros beyond them: {@code 10.5000 INR} is {@code "10.50"}, {@code 0.3333 INR} is {@code "0.3333"}.
     */
    public String toPlainString() {
        BigDecimal stripped = amount.stripTrailingZeros();
        int minorDigits = minorDigits(currency);
        BigDecimal shown = stripped.scale() < minorDigits
                ? stripped.setScale(minorDigits, RoundingMode.UNNECESSARY)
                : stripped;
        return shown.toPlainString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Money other)) {
            return false;
        }
        return currency.equals(other.currency) && amount.compareTo(other.amount) == 0;
    }

    /** Consistent with {@link #equals}: hashes the scale-independent value. */
    @Override
    public int hashCode() {
        return Objects.hash(amount.stripTrailingZeros(), currency);
    }

    @Override
    public String toString() {
        return currency.getCurrencyCode() + " " + toPlainString();
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (!currency.equals(other.currency)) {
            throw new CurrencyMismatchException(currency, other.currency);
        }
    }

    /**
     * Money can only hold currencies with a defined minor unit of at most {@link #SCALE} digits. Codes such as
     * XAU, XXX or XDR report -1 and are rejected here, at construction, rather than on first display.
     */
    private static Currency requireSupported(Currency currency) {
        Objects.requireNonNull(currency, "currency");
        int digits = currency.getDefaultFractionDigits();
        if (digits < 0 || digits > SCALE) {
            throw new UnsupportedCurrencyException(currency);
        }
        return currency;
    }

    private static int minorDigits(Currency currency) {
        return requireSupported(currency).getDefaultFractionDigits();
    }
}
