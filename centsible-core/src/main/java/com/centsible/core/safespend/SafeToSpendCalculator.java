package com.centsible.core.safespend;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Safe to spend per day for the rest of the month (India dates).
 *
 * <pre>
 *   spendable     = availableBalance - upcomingEmis - mabReserve - remainingFixedCosts - savingsGoal
 *   daysRemaining = daysInMonth - dayOfMonth(today) + 1          (today included)
 *   perDay        = spendable / daysRemaining                     (4 decimals, HALF_EVEN)
 * </pre>
 *
 * A negative result is returned as is with {@link Status#SHORTFALL}; it is never clamped to zero.
 */
public final class SafeToSpendCalculator {

    private SafeToSpendCalculator() {
    }

    public enum Status {
        OK, ZERO, SHORTFALL
    }

    /** Every deduction must be zero or positive; the available balance may be negative. */
    public record Inputs(Money availableBalance, Money upcomingEmis, Money mabReserve, Money remainingFixedCosts,
                         Money savingsGoal) {
        public Inputs {
            Objects.requireNonNull(availableBalance, "availableBalance");
            requireDeduction(upcomingEmis, "upcomingEmis");
            requireDeduction(mabReserve, "mabReserve");
            requireDeduction(remainingFixedCosts, "remainingFixedCosts");
            requireDeduction(savingsGoal, "savingsGoal");
        }

        private static void requireDeduction(Money value, String name) {
            Objects.requireNonNull(value, name);
            if (value.isNegative()) {
                throw new DomainValidationException(name + " must not be negative.");
            }
        }
    }

    public record Result(LocalDate today, int daysRemaining, Inputs inputs, Money spendableThisMonth, Money perDay,
                         Status status) {
        public boolean shortfall() {
            return status == Status.SHORTFALL;
        }
    }

    public static int daysRemainingIncludingToday(LocalDate today) {
        return today.lengthOfMonth() - today.getDayOfMonth() + 1;
    }

    public static Result compute(LocalDate today, Inputs inputs) {
        Objects.requireNonNull(today, "today");
        Objects.requireNonNull(inputs, "inputs");
        Money spendable = inputs.availableBalance()
                .minus(inputs.upcomingEmis())
                .minus(inputs.mabReserve())
                .minus(inputs.remainingFixedCosts())
                .minus(inputs.savingsGoal());
        int days = daysRemainingIncludingToday(today);
        Money perDay = spendable.dividedBy(days, Money.CALCULATION_ROUNDING);
        // Decided on the unrounded total, so a tiny shortfall that rounds to 0.0000 per day is still flagged.
        Status status = spendable.isNegative() ? Status.SHORTFALL : spendable.isZero() ? Status.ZERO : Status.OK;
        return new Result(today, days, inputs, spendable, perDay, status);
    }
}
