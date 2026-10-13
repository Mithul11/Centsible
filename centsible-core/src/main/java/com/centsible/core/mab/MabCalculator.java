package com.centsible.core.mab;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;

import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Monthly average balance (MAB) for one account and month, as of a given day (India date).
 *
 * <ul>
 *   <li><b>Daily closing balance</b> = opening balance (end of the previous month) plus every ledger change dated on
 *       or before that day. A day without entries carries the previous closing balance forward.</li>
 *   <li><b>Closed days</b> are the days of the month <em>before</em> {@code today}; today's closing balance is not
 *       final yet, so today counts as a remaining day. On the 1st no day is closed; after the month ends all are.</li>
 *   <li>{@code currentAverage = sumOfClosingBalancesSoFar / closedDays} (absent when no day is closed).</li>
 *   <li>{@code projectedAverage = (sumOfClosingBalancesSoFar + currentBalance * daysRemaining) / daysInMonth}, i.e. if
 *       the balance stays as it is now (end of today, including today's entries) for the rest of the month.</li>
 *   <li>{@code requiredDailyBalance = (requiredMab * daysInMonth - sumOfClosingBalancesSoFar) / daysRemaining}.
 *       When the numerator is zero or negative the target is already secured: the status says so and the required
 *       balance is reported as 0 rather than a meaningless negative figure. When {@code daysRemaining = 0} the
 *       month is over and there is no required balance; the status is MET or MISSED.</li>
 * </ul>
 * Every division is to 4 decimal places, HALF_EVEN. Entries dated after {@code today} are ignored.
 */
public final class MabCalculator {

    public static final RoundingMode ROUNDING = Money.CALCULATION_ROUNDING;

    private MabCalculator() {
    }

    public enum Status {
        /** The rest of the month can be at any balance and the MAB is still met. */
        ALREADY_SECURED,
        /** The current balance, held for the rest of the month, meets the MAB. */
        ON_TRACK,
        /** The current balance is below the required daily balance. */
        AT_RISK,
        /** Month over and the average met the requirement. */
        MET,
        /** Month over and the average fell short. */
        MISSED
    }

    public record DailyClosing(LocalDate date, Money balance, boolean isFinal) {
    }

    /**
     * @param currentAverage       null when no day of the month is closed yet
     * @param requiredDailyBalance null when the month is over; zero when already secured
     * @param shortfallToday       how far the current balance is below the required daily balance (zero if not)
     */
    public record MabResult(YearMonth month, LocalDate asOf, Money requiredMab, int daysInMonth, int closedDays,
                            int daysRemaining, Money sumOfClosingBalancesSoFar, Money currentBalance,
                            Money currentAverage, Money projectedAverage, Money requiredDailyBalance,
                            Money shortfallToday, Status status, List<DailyClosing> dailyClosings) {
    }

    public static MabResult compute(YearMonth month, LocalDate today, Money openingBalance,
                                    Map<LocalDate, Money> netChangeByDay, Money requiredMab) {
        Objects.requireNonNull(month, "month");
        Objects.requireNonNull(today, "today");
        Objects.requireNonNull(openingBalance, "openingBalance");
        Objects.requireNonNull(netChangeByDay, "netChangeByDay");
        Objects.requireNonNull(requiredMab, "requiredMab");
        if (requiredMab.isNegative()) {
            throw new DomainValidationException("Required MAB must not be negative.");
        }
        if (today.isBefore(month.atDay(1))) {
            throw new DomainValidationException("MAB cannot be computed for a month that has not started.");
        }
        int daysInMonth = month.lengthOfMonth();
        LocalDate monthEnd = month.atEndOfMonth();
        boolean monthOver = today.isAfter(monthEnd);
        int closedDays = monthOver ? daysInMonth : today.getDayOfMonth() - 1;
        int daysRemaining = daysInMonth - closedDays;
        LocalDate lastKnownDay = monthOver ? monthEnd : today;

        List<DailyClosing> closings = new ArrayList<>();
        Money balance = openingBalance;
        Money sumSoFar = Money.zero(openingBalance.currency());
        for (LocalDate day = month.atDay(1); !day.isAfter(lastKnownDay); day = day.plusDays(1)) {
            Money change = netChangeByDay.get(day);
            if (change != null) {
                balance = balance.plus(change);
            }
            boolean isFinal = day.getDayOfMonth() <= closedDays;
            if (isFinal) {
                sumSoFar = sumSoFar.plus(balance);
            }
            closings.add(new DailyClosing(day, balance, isFinal));
        }
        Money currentBalance = balance;

        Money currentAverage = closedDays == 0 ? null : sumSoFar.dividedBy(closedDays, ROUNDING);
        Money projectedAverage = sumSoFar.plus(currentBalance.times(daysRemaining)).dividedBy(daysInMonth, ROUNDING);

        Money requiredDaily;
        Money shortfall = Money.zero(openingBalance.currency());
        Status status;
        if (daysRemaining == 0) {
            requiredDaily = null;
            status = currentAverage.isGreaterThanOrEqualTo(requiredMab) ? Status.MET : Status.MISSED;
        } else {
            Money stillNeeded = requiredMab.times(daysInMonth).minus(sumSoFar);
            if (!stillNeeded.isPositive()) {
                requiredDaily = Money.zero(openingBalance.currency());
                status = Status.ALREADY_SECURED;
            } else {
                requiredDaily = stillNeeded.dividedBy(daysRemaining, ROUNDING);
                if (currentBalance.isGreaterThanOrEqualTo(requiredDaily)) {
                    status = Status.ON_TRACK;
                } else {
                    status = Status.AT_RISK;
                    shortfall = requiredDaily.minus(currentBalance);
                }
            }
        }
        return new MabResult(month, today, requiredMab, daysInMonth, closedDays, daysRemaining, sumSoFar,
                currentBalance, currentAverage, projectedAverage, requiredDaily, shortfall, status, List.copyOf(closings));
    }
}
