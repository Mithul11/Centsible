package com.centsible.core.goal;

import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Savings goal progress as of a day (India date).
 *
 * <ul>
 *   <li><b>monthsRemaining</b> counts calendar months from the current month to the target date's month,
 *       <em>both inclusive</em>: today 13 Oct 2026 and target 31 Mar 2027 gives Oct, Nov, Dec, Jan, Feb, Mar = 6.
 *       Today 31 Oct and target 1 Nov gives 2 (both months still have a day left). A target date already past gives
 *       0 and the goal is OVERDUE.</li>
 *   <li><b>requiredMonthly</b> = (target - savedBeforeThisMonth) / monthsRemaining, 4 decimals HALF_EVEN. It is based on
 *       what was saved <em>before</em> the current month so it stays fixed during the month. Overdue: the whole
 *       outstanding amount. Never below zero.</li>
 *   <li><b>stillToSaveThisMonth</b> = min(remaining, max(0, requiredMonthly - contributedThisMonth)): what
 *       safe-to-spend holds back. The cap matters after a withdrawal this month (a negative contribution).</li>
 *   <li><b>remaining</b> = max(0, target - saved), saved = savedBeforeThisMonth + contributedThisMonth.</li>
 *   <li><b>percentSaved</b> = saved * 100 / target, 2 decimals HALF_EVEN.</li>
 * </ul>
 */
public final class GoalCalculator {

    public static final RoundingMode ROUNDING = Money.CALCULATION_ROUNDING;

    private GoalCalculator() {
    }

    public enum Status {
        IN_PROGRESS, ACHIEVED, OVERDUE
    }

    public record GoalProgress(Money target, LocalDate targetDate, Money saved, Money remaining, BigDecimal percentSaved,
                               int monthsRemaining, Money requiredMonthly, Money contributedThisMonth,
                               Money stillToSaveThisMonth, Status status) {
    }

    /** Inclusive count of calendar months from {@code today}'s month to {@code targetDate}'s month; 0 if past. */
    public static int monthsRemaining(LocalDate today, LocalDate targetDate) {
        if (targetDate.isBefore(today)) {
            return 0;
        }
        return Math.toIntExact(ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(targetDate)) + 1);
    }

    public static GoalProgress compute(Money target, LocalDate targetDate, Money savedBeforeThisMonth,
                                       Money contributedThisMonth, LocalDate today) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(targetDate, "targetDate");
        Objects.requireNonNull(savedBeforeThisMonth, "savedBeforeThisMonth");
        Objects.requireNonNull(contributedThisMonth, "contributedThisMonth");
        Objects.requireNonNull(today, "today");
        Money zero = Money.zero(target.currency());
        Money saved = savedBeforeThisMonth.plus(contributedThisMonth);
        Money remaining = max(target.minus(saved), zero);
        BigDecimal percent = saved.toBigDecimal().multiply(BigDecimal.valueOf(100))
                .divide(target.toBigDecimal(), 2, ROUNDING);
        int months = monthsRemaining(today, targetDate);

        Status status;
        Money requiredMonthly;
        Money outstandingAtMonthStart = max(target.minus(savedBeforeThisMonth), zero);
        if (!remaining.isPositive()) {
            status = Status.ACHIEVED;
            requiredMonthly = zero;
        } else if (months == 0) {
            status = Status.OVERDUE;
            requiredMonthly = outstandingAtMonthStart;
        } else {
            status = Status.IN_PROGRESS;
            requiredMonthly = outstandingAtMonthStart.dividedBy(months, ROUNDING);
        }
        // Capped at what remains: a withdrawal this month must not make the month's ask exceed the whole gap.
        Money stillThisMonth = status == Status.ACHIEVED ? zero
                : min(max(requiredMonthly.minus(contributedThisMonth), zero), remaining);
        return new GoalProgress(target, targetDate, saved, remaining, percent, months, requiredMonthly,
                contributedThisMonth, stillThisMonth, status);
    }

    private static Money min(Money a, Money b) {
        return a.isLessThanOrEqualTo(b) ? a : b;
    }

    private static Money max(Money a, Money b) {
        return a.isGreaterThanOrEqualTo(b) ? a : b;
    }
}
