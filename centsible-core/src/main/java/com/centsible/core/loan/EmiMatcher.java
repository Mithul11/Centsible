package com.centsible.core.loan;

import com.centsible.core.money.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Matches scheduled instalments to recorded debits, deterministically.
 *
 * <ul>
 *   <li><b>Date window:</b> a debit can pay an instalment if it is dated from {@link #DAYS_BEFORE_DUE} days before
 *       to {@link #DAYS_AFTER_DUE} days after the due date, inclusive.</li>
 *   <li><b>Amount tolerance:</b> {@code |debit - payment| <= max(1.00, 1% of payment)} (the 1% is computed at 4 decimals,
 *       HALF_EVEN). Covers banks that round EMIs to the rupee.</li>
 *   <li><b>One debit pays one instalment</b>, across all of a user's loans ({@link #matchAll}). Instalments are matched
 *       by due date, then loan ID, then instalment number; each takes the eligible unused debit closest to its due
 *       date, then closest in amount, then the earliest date, then the lowest ID.</li>
 *   <li><b>Status</b> as of {@code today}: PAID if matched; otherwise UPCOMING when the due date is after today,
 *       DUE while today is within the grace period ({@link #GRACE_DAYS} days after the due date, the same as the
 *       date window so a late but valid debit can still arrive), and MISSED after it.</li>
 * </ul>
 */
public final class EmiMatcher {

    public static final int DAYS_BEFORE_DUE = 5;
    public static final int DAYS_AFTER_DUE = 5;
    public static final int GRACE_DAYS = DAYS_AFTER_DUE;
    public static final BigDecimal MIN_AMOUNT_TOLERANCE = new BigDecimal("1.00");
    public static final BigDecimal RELATIVE_AMOUNT_TOLERANCE = new BigDecimal("0.01");

    private EmiMatcher() {
    }

    public enum Status {
        PAID, UPCOMING, DUE, MISSED
    }

    /** A recorded debit that might pay an EMI. */
    public record Debit(UUID transactionId, LocalDate date, Money amount) {
    }

    public record InstalmentStatus(ScheduledInstalment instalment, Status status, Debit matchedDebit) {
    }

    /**
     * One loan's schedule with the debits that may pay it (already filtered to the loan's account, if it has one).
     * Debits of different loans may overlap; {@link #matchAll} makes sure one debit pays at most one instalment.
     */
    public record LoanDebits(UUID loanId, List<ScheduledInstalment> schedule, List<Debit> debits) {
        public LoanDebits {
            Objects.requireNonNull(loanId, "loanId");
            schedule = List.copyOf(schedule);
            debits = List.copyOf(debits);
        }
    }

    /** Matches a single loan's schedule; the same rules as {@link #matchAll} for one loan. */
    public static List<InstalmentStatus> match(List<ScheduledInstalment> schedule, List<Debit> debits, LocalDate today) {
        UUID only = new UUID(0, 0);
        return matchAll(List.of(new LoanDebits(only, schedule, debits)), today).get(only);
    }

    /**
     * Matches every loan of a user in one pass with a single set of used debits, so a debit can never pay EMIs on two
     * loans. Instalments are visited in a deterministic order: by due date, then loan ID, then instalment number. Each
     * takes the best eligible unused debit (see the class comment).
     *
     * @return per loan ID, the statuses in the loan's schedule order
     */
    public static Map<UUID, List<InstalmentStatus>> matchAll(List<LoanDebits> loans, LocalDate today) {
        Objects.requireNonNull(today, "today");
        record Pending(LoanDebits loan, int index, ScheduledInstalment instalment) {
        }
        List<Pending> order = new ArrayList<>();
        Map<UUID, List<Debit>> debitsByDate = new HashMap<>();
        Map<UUID, InstalmentStatus[]> results = new LinkedHashMap<>();
        for (LoanDebits loan : loans) {
            if (results.containsKey(loan.loanId())) {
                throw new IllegalArgumentException("Loan " + loan.loanId() + " is listed twice.");
            }
            results.put(loan.loanId(), new InstalmentStatus[loan.schedule().size()]);
            List<Debit> sorted = new ArrayList<>(loan.debits());
            sorted.sort(Comparator.comparing(Debit::date).thenComparing(Debit::transactionId));
            debitsByDate.put(loan.loanId(), sorted);
            for (int i = 0; i < loan.schedule().size(); i++) {
                order.add(new Pending(loan, i, loan.schedule().get(i)));
            }
        }
        order.sort(Comparator.<Pending, LocalDate>comparing(p -> p.instalment().dueDate())
                .thenComparing(p -> p.loan().loanId())
                .thenComparingInt(p -> p.instalment().number()));

        Set<UUID> used = new HashSet<>();
        for (Pending pending : order) {
            ScheduledInstalment instalment = pending.instalment();
            Optional<Debit> match = bestDebit(instalment, debitsByDate.get(pending.loan().loanId()), used);
            InstalmentStatus status;
            if (match.isPresent()) {
                used.add(match.get().transactionId());
                status = new InstalmentStatus(instalment, Status.PAID, match.get());
            } else {
                status = new InstalmentStatus(instalment, statusWithoutDebit(instalment.dueDate(), today), null);
            }
            results.get(pending.loan().loanId())[pending.index()] = status;
        }
        Map<UUID, List<InstalmentStatus>> out = new LinkedHashMap<>();
        results.forEach((loanId, statuses) -> out.put(loanId, List.of(statuses)));
        return out;
    }

    /** Scans only the debits dated inside the instalment's window ({@code sortedDebits} is sorted by date). */
    private static Optional<Debit> bestDebit(ScheduledInstalment instalment, List<Debit> sortedDebits, Set<UUID> used) {
        LocalDate due = instalment.dueDate();
        LocalDate earliest = due.minusDays(DAYS_BEFORE_DUE);
        LocalDate latest = due.plusDays(DAYS_AFTER_DUE);
        Comparator<Debit> preference = Comparator
                .<Debit>comparingLong(d -> Math.abs(ChronoUnit.DAYS.between(due, d.date())))
                .thenComparing(d -> d.amount().minus(instalment.payment()).abs())
                .thenComparing(Debit::date)
                .thenComparing(Debit::transactionId);
        Debit best = null;
        for (int i = firstOnOrAfter(sortedDebits, earliest); i < sortedDebits.size(); i++) {
            Debit debit = sortedDebits.get(i);
            if (debit.date().isAfter(latest)) {
                break;
            }
            if (!used.contains(debit.transactionId()) && withinTolerance(instalment.payment(), debit.amount())
                    && (best == null || preference.compare(debit, best) < 0)) {
                best = debit;
            }
        }
        return Optional.ofNullable(best);
    }

    private static int firstOnOrAfter(List<Debit> sortedDebits, LocalDate date) {
        int low = 0;
        int high = sortedDebits.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (sortedDebits.get(mid).date().isBefore(date)) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    static Status statusWithoutDebit(LocalDate dueDate, LocalDate today) {
        if (dueDate.isAfter(today)) {
            return Status.UPCOMING;
        }
        return today.isAfter(dueDate.plusDays(GRACE_DAYS)) ? Status.MISSED : Status.DUE;
    }

    static boolean withinWindow(LocalDate dueDate, LocalDate debitDate) {
        return !debitDate.isBefore(dueDate.minusDays(DAYS_BEFORE_DUE)) && !debitDate.isAfter(dueDate.plusDays(DAYS_AFTER_DUE));
    }

    static boolean withinTolerance(Money expected, Money actual) {
        if (!expected.currency().equals(actual.currency())) {
            return false;
        }
        BigDecimal relative = expected.toBigDecimal().multiply(RELATIVE_AMOUNT_TOLERANCE).setScale(Money.SCALE, RoundingMode.HALF_EVEN);
        BigDecimal tolerance = relative.max(MIN_AMOUNT_TOLERANCE);
        return actual.minus(expected).abs().toBigDecimal().compareTo(tolerance) <= 0;
    }
}
