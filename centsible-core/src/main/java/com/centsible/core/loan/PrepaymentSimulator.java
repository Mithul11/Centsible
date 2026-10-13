package com.centsible.core.loan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * What a one-off part prepayment would change, keeping the EMI and shortening the tenure. Computed facts only.
 *
 * <p>The prepayment is applied right after instalment {@code k} ({@code 0 <= k < n}; 0 means before the first
 * instalment). The baseline is the stored schedule's instalments {@code k+1..n}. The new schedule starts from
 * {@code closingBalance_k - prepayment} and repeats the schedule's rule each month:
 * {@code interest = round_paise(balance * r, HALF_EVEN)}; if {@code balance + interest <= EMI} this is the last
 * instalment (pays the balance plus interest), otherwise {@code principal = EMI - interest}. If the loan reaches the
 * original last instalment number it absorbs the remainder exactly as the stored schedule does, so the new tenure
 * never exceeds the old one.
 *
 * <pre>
 *   interestSaved = baselineInterest - newInterest
 *   monthsSaved   = (n - k) - newMonths
 * </pre>
 *
 * A prepayment at or above the outstanding balance closes the loan: newMonths = 0, newInterest = 0.
 */
public final class PrepaymentSimulator {

    private PrepaymentSimulator() {
    }

    public static PrepaymentResult simulate(List<ScheduledInstalment> schedule, BigDecimal annualRatePercent,
                                            int afterInstalment, Money prepayment) {
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(prepayment, "prepayment");
        int n = schedule.size();
        if (n == 0) {
            throw new DomainValidationException("The loan has no schedule.");
        }
        if (afterInstalment < 0 || afterInstalment >= n) {
            throw new DomainValidationException("afterInstalment must be between 0 and " + (n - 1) + ".");
        }
        if (!prepayment.isPositive()) {
            throw new DomainValidationException("Prepayment must be positive.");
        }
        if (prepayment.roundedToMinorUnit(EmiCalculator.ROUNDING).compareTo(prepayment) != 0) {
            throw new DomainValidationException("Prepayment must be a whole number of paise.");
        }
        Money outstanding = schedule.get(afterInstalment).openingBalance();
        List<ScheduledInstalment> remaining = schedule.subList(afterInstalment, n);
        Money baselineInterest = Money.sum(remaining.stream().map(ScheduledInstalment::interest).toList(),
                outstanding.currency());
        int baselineMonths = remaining.size();
        // The first row always pays exactly the EMI (or, for a one-instalment loan, everything).
        Money emi = schedule.get(0).payment();

        Money appliedPrepayment = prepayment.isGreaterThan(outstanding) ? outstanding : prepayment;
        Money balance = outstanding.minus(appliedPrepayment);
        EmiCalculator.monthlyRate(annualRatePercent); // validates the rate
        Money newInterest = Money.zero(outstanding.currency());
        int newMonths = 0;
        while (balance.isPositive()) {
            newMonths++;
            Money interest = EmiCalculator.interestOnAnnualRate(balance, annualRatePercent);
            newInterest = newInterest.plus(interest);
            boolean last = newMonths == baselineMonths || balance.plus(interest).isLessThanOrEqualTo(emi);
            if (last) {
                balance = Money.zero(balance.currency());
            } else {
                balance = balance.minus(emi.minus(interest));
            }
        }
        return new PrepaymentResult(outstanding, appliedPrepayment, emi, baselineMonths, baselineInterest, newMonths,
                newInterest, baselineInterest.minus(newInterest), baselineMonths - newMonths);
    }

    /**
     * @param appliedPrepayment the prepayment, capped at the outstanding balance
     */
    public record PrepaymentResult(Money outstandingBefore, Money appliedPrepayment, Money emi, int baselineMonths,
                                   Money baselineInterest, int newMonths, Money newInterest, Money interestSaved,
                                   int monthsSaved) {
    }
}
