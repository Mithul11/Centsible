package com.centsible.core.loan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Reducing-balance EMI and amortization schedule.
 *
 * <pre>
 *   r   = annualRatePercent / 12 / 100                       (monthly rate, exact to 34 significant digits)
 *   EMI = P * r * (1 + r)^n / ((1 + r)^n - 1)                 (r &gt; 0)
 *   EMI = P / n                                               (r = 0)
 * </pre>
 *
 * Intermediate values use {@link MathContext#DECIMAL128} (34 significant digits, HALF_EVEN). The EMI is then
 * rounded <b>up</b> (CEILING) to the currency's minor unit (paise), because that is what is actually debited.
 *
 * <p><b>Rounding decision.</b> The EMI is rounded up so every instalment repays principal; the schedule ends when
 * the balance reaches zero; per-month interest is HALF_EVEN. CLAUDE.md asks for HALF_EVEN in calculations, and the
 * interest is exactly that, but the EMI is a contract amount: rounding it down (which HALF_EVEN does about half the
 * time) can leave an instalment that pays no principal at all (1,00,000 at 36% for 480 months: EMI 3,000.00 equals
 * the month-1 interest) or a large final balloon (1,00,000 at 24% for 360 months: last instalment 2,299.95 against
 * an EMI of 2,001.60). Rounded up, the EMI exceeds the exact annuity by under one paisa, so the balance falls at
 * least as fast as the exact schedule (up to per-month interest rounding) and the last instalment stays close to the
 * EMI instead of growing into a balloon.
 *
 * <p>Schedule, for instalments k = 1..n: {@code interest_k = round_paise(balance_{k-1} * annualRatePercent / 1200,
 * HALF_EVEN)} (multiplied first and divided once, so the only rounding is the final one to paise and an exact
 * half-paisa tie rounds HALF_EVEN even when r itself does not terminate, e.g. 10% p.a.),
 * {@code principal_k = EMI - interest_k} (never more than the remaining balance), and the <b>last instalment</b>
 * pays the whole remaining balance as principal plus its own interest, so it absorbs every rounding difference
 * and the principal column sums to exactly P.
 *
 * <p>Because the EMI is rounded up, the balance can reach zero before instalment n. The schedule then <b>stops</b>
 * at the instalment that clears it, so it has at most n rows and never an instalment of 0.00; the loan keeps the
 * requested tenure as a term of the contract.
 */
public final class EmiCalculator {

    /** 34 significant digits, HALF_EVEN; used for r, (1+r)^n and the EMI before it is rounded. */
    public static final MathContext MC = MathContext.DECIMAL128;
    public static final RoundingMode ROUNDING = Money.CALCULATION_ROUNDING;
    public static final int MAX_TENURE_MONTHS = 600;
    /** Annual rate is a percentage, 0 to 100 inclusive, with at most four decimals. */
    public static final BigDecimal MAX_ANNUAL_RATE_PERCENT = BigDecimal.valueOf(100);

    private static final BigDecimal TWELVE_HUNDRED = BigDecimal.valueOf(1200);

    private EmiCalculator() {
    }

    /** {@code annualRatePercent / 12 / 100}, computed as one exact-to-34-digits division by 1200. */
    public static BigDecimal monthlyRate(BigDecimal annualRatePercent) {
        requireRate(annualRatePercent);
        return annualRatePercent.divide(TWELVE_HUNDRED, MC);
    }

    /** The EMI rounded up (CEILING) to the minor unit (paise for INR); see the class comment for why. */
    public static Money emi(Money principal, BigDecimal annualRatePercent, int tenureMonths) {
        requireTerms(principal, annualRatePercent, tenureMonths);
        BigDecimal p = principal.toBigDecimal();
        BigDecimal r = monthlyRate(annualRatePercent);
        BigDecimal raw;
        if (r.signum() == 0) {
            raw = p.divide(BigDecimal.valueOf(tenureMonths), MC);
        } else {
            BigDecimal growth = BigDecimal.ONE.add(r).pow(tenureMonths, MC);
            raw = p.multiply(r, MC).multiply(growth, MC).divide(growth.subtract(BigDecimal.ONE), MC);
        }
        return Money.of(raw.setScale(principal.currency().getDefaultFractionDigits(), RoundingMode.CEILING),
                principal.currency());
    }

    /**
     * The schedule: at most {@code tenureMonths} rows, ending with the instalment that brings the balance to zero.
     * Due dates are {@code firstDueDate.plusMonths(k - 1)} (31 Jan, 28 Feb, 31 Mar...).
     */
    public static List<ScheduledInstalment> schedule(Money principal, BigDecimal annualRatePercent, int tenureMonths,
                                                     LocalDate firstDueDate) {
        Objects.requireNonNull(firstDueDate, "firstDueDate");
        Money emi = emi(principal, annualRatePercent, tenureMonths);
        List<ScheduledInstalment> rows = new ArrayList<>(tenureMonths);
        Money balance = principal;
        for (int k = 1; k <= tenureMonths && balance.isPositive(); k++) {
            Money interest = interestOnAnnualRate(balance, annualRatePercent);
            Money principalPart;
            if (k == tenureMonths) {
                principalPart = balance;
            } else {
                principalPart = emi.minus(interest);
                if (principalPart.isGreaterThan(balance)) {
                    principalPart = balance;
                }
            }
            Money closing = balance.minus(principalPart);
            rows.add(new ScheduledInstalment(k, firstDueDate.plusMonths(k - 1L), balance,
                    principalPart.plus(interest), principalPart, interest, closing));
            balance = closing;
        }
        return Collections.unmodifiableList(rows);
    }

    /**
     * One month's interest on {@code balance} for a monthly rate obtained from {@link #monthlyRate}. The rate is
     * converted back to the annual percentage it came from (annual rates have at most 4 decimals and the monthly rate
     * is exact to 34 significant digits, so {@code r * 1200} rounded to 4 places recovers it exactly) and the interest
     * is computed by {@link #interestOnAnnualRate}, avoiding the double rounding of a truncated non-terminating r.
     */
    static Money interestOn(Money balance, BigDecimal monthlyRate) {
        BigDecimal annual = monthlyRate.multiply(TWELVE_HUNDRED).setScale(4, ROUNDING);
        return interestOnAnnualRate(balance, annual);
    }

    /**
     * One month's interest: {@code balance * annualRatePercent / 1200}, the product is exact and the single division
     * rounds HALF_EVEN straight to the minor unit (paise).
     */
    static Money interestOnAnnualRate(Money balance, BigDecimal annualRatePercent) {
        java.util.Currency currency = balance.currency();
        BigDecimal interest = balance.toBigDecimal().multiply(annualRatePercent)
                .divide(TWELVE_HUNDRED, currency.getDefaultFractionDigits(), ROUNDING);
        return Money.of(interest, currency);
    }

    /** Rounds once, HALF_EVEN, straight to the minor unit (rounding to 4 places first could double-round). */
    static Money toMinorUnit(BigDecimal value, java.util.Currency currency) {
        return Money.of(value.setScale(currency.getDefaultFractionDigits(), ROUNDING), currency);
    }

    static void requireTerms(Money principal, BigDecimal annualRatePercent, int tenureMonths) {
        Objects.requireNonNull(principal, "principal");
        if (!principal.isPositive()) {
            throw new DomainValidationException("Loan principal must be positive.");
        }
        if (principal.roundedToMinorUnit(ROUNDING).compareTo(principal) != 0) {
            throw new DomainValidationException("Loan principal must be a whole number of paise.");
        }
        requireRate(annualRatePercent);
        if (tenureMonths < 1 || tenureMonths > MAX_TENURE_MONTHS) {
            throw new DomainValidationException("Tenure must be 1 to " + MAX_TENURE_MONTHS + " months.");
        }
    }

    private static void requireRate(BigDecimal annualRatePercent) {
        Objects.requireNonNull(annualRatePercent, "annualRatePercent");
        if (annualRatePercent.signum() < 0 || annualRatePercent.compareTo(MAX_ANNUAL_RATE_PERCENT) > 0) {
            throw new DomainValidationException("Annual interest rate must be between 0 and 100 percent.");
        }
        if (annualRatePercent.stripTrailingZeros().scale() > 4) {
            throw new DomainValidationException("Annual interest rate may have at most 4 decimal places.");
        }
    }
}
