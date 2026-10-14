package com.centsible.core.safespend;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import com.centsible.core.safespend.SafeToSpendCalculator.Inputs;
import com.centsible.core.safespend.SafeToSpendCalculator.Result;

import java.util.Objects;

/**
 * What a hypothetical one-off payment today would do to this month's safe-to-spend. The payment is taken from the
 * available balance and safe-to-spend is recomputed with the same deductions:
 *
 * <pre>
 *   after     = SafeToSpendCalculator.compute(today, inputs with availableBalance - payment)
 *   affordable = after.spendableThisMonth >= 0
 * </pre>
 *
 * Nothing is paid or recorded; this is a calculation only.
 */
public record Affordability(Money payment, Result before, Result after, boolean affordable) {

    public static Affordability of(Result before, Money payment) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(payment, "payment");
        if (!payment.isPositive()) {
            throw new DomainValidationException("The payment must be positive.");
        }
        Inputs in = before.inputs();
        if (!payment.currency().equals(in.availableBalance().currency())) {
            throw new DomainValidationException("The payment must be in "
                    + in.availableBalance().currency().getCurrencyCode() + ".");
        }
        Result after = SafeToSpendCalculator.compute(before.today(), new Inputs(in.availableBalance().minus(payment),
                in.upcomingEmis(), in.mabReserve(), in.remainingFixedCosts(), in.savingsGoal()));
        return new Affordability(payment, before, after, !after.spendableThisMonth().isNegative());
    }
}
