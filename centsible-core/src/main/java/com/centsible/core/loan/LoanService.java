package com.centsible.core.loan;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.common.SupportedDates;
import com.centsible.core.common.TimeZones;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.idempotency.IdempotentOperation;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.loan.EmiMatcher.Debit;
import com.centsible.core.loan.EmiMatcher.InstalmentStatus;
import com.centsible.core.loan.EmiMatcher.LoanDebits;
import com.centsible.core.loan.EmiMatcher.Status;
import com.centsible.core.loan.PrepaymentSimulator.PrepaymentResult;
import com.centsible.core.money.Money;
import com.centsible.core.money.SupportedCurrencies;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Loans, their stored schedules, EMI debit matching and prepayment simulation. Scoped to the requesting user. */
@Service
public class LoanService {

    public static final int MAX_NAME_LENGTH = 100;
    /** Loans are never deleted, so every loan counts. Caps the matching work of status and safe-to-spend. */
    public static final int MAX_LOANS_PER_USER = 50;
    /** The first due date may be at most this many years before today (India)... */
    public static final int MAX_YEARS_IN_PAST = 50;
    /** ...and at most this many years after it. */
    public static final int MAX_YEARS_IN_FUTURE = 10;

    private final LoanRepository loans;
    private final LoanInstalmentRepository instalments;
    private final LedgerReader ledger;
    private final IdempotentExecutor idempotent;
    private final Clock clock;

    public LoanService(LoanRepository loans, LoanInstalmentRepository instalments, LedgerReader ledger,
                       IdempotentExecutor idempotent, Clock clock) {
        this.loans = loans;
        this.instalments = instalments;
        this.ledger = ledger;
        this.idempotent = idempotent;
        this.clock = clock;
    }

    /** @param accountId optional: the user's account the EMI is debited from; when absent any account matches */
    public record CreateLoan(String name, Money principal, BigDecimal annualRatePercent, int tenureMonths,
                             LocalDate firstDueDate, UUID accountId) {
    }

    public record LoanView(UUID id, String name, Money principal, BigDecimal annualRatePercent, int tenureMonths,
                           LocalDate firstDueDate, Money emi, UUID accountId, Money totalInterest, Money totalPayable,
                           long version) {
    }

    /**
     * @param scheduledOutstanding principal still owed per the schedule after every instalment due on or before today
     * @param missed               instalments with no matching debit after the grace period: the warning list
     */
    public record LoanStatusView(LoanView loan, LocalDate asOf, Money scheduledOutstanding, int instalmentsDue,
                                 int instalmentsPaid, List<InstalmentStatus> instalments, List<InstalmentStatus> missed) {
    }

    public IdempotentResult<LoanView> create(UUID userId, IdempotencyKey key, CreateLoan command) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(key, "key");
        String name = requireName(command.name());
        if (command.principal() == null) {
            throw new DomainValidationException("Principal is required.");
        }
        if (!SupportedCurrencies.isSupported(command.principal().currency())) {
            throw new DomainValidationException("Unsupported currency: "
                    + command.principal().currency().getCurrencyCode() + ".");
        }
        if (command.annualRatePercent() == null) {
            throw new DomainValidationException("Annual interest rate is required.");
        }
        requireFirstDueDate(command.firstDueDate());
        // Validates the terms before anything is claimed.
        List<ScheduledInstalment> schedule = EmiCalculator.schedule(command.principal(), command.annualRatePercent(),
                command.tenureMonths(), command.firstDueDate());
        Money emi = EmiCalculator.emi(command.principal(), command.annualRatePercent(), command.tenureMonths());
        if (!emi.isPositive()) {
            throw new DomainValidationException("These terms give an EMI of " + emi.toPlainString()
                    + "; the principal is too small for the tenure.");
        }
        String fingerprint = RequestFingerprint.of(name, command.principal().toPlainString(),
                command.principal().currency().getCurrencyCode(),
                command.annualRatePercent().stripTrailingZeros().toPlainString(), command.tenureMonths(),
                command.firstDueDate(), command.accountId());

        return idempotent.execute(userId, key, IdempotentOperation.CREATE_LOAN, fingerprint, loanId -> {
            // Checked only for a new key, so a retry of a loan that was already created still returns it.
            if (loans.countByUserId(userId) >= MAX_LOANS_PER_USER) {
                throw new DomainValidationException("A user can have at most " + MAX_LOANS_PER_USER + " loans.");
            }
            if (command.accountId() != null) {
                AccountView account = ledger.requireAccount(userId, command.accountId());
                if (!account.currency().equals(command.principal().currency())) {
                    throw new DomainValidationException("The EMI account must be in the loan's currency.");
                }
            }
            loans.saveAndFlush(new Loan(loanId, userId, name, command.principal(), command.annualRatePercent(),
                    command.tenureMonths(), command.firstDueDate(), emi, command.accountId(), key.value(),
                    clock.instant().truncatedTo(ChronoUnit.MICROS)));
            instalments.saveAll(schedule.stream().map(row -> new LoanInstalment(loanId, userId, row)).toList());
            instalments.flush();
        }, (owner, loanId) -> toView(require(owner, loanId), schedule(owner, loanId)));
    }

    @Transactional(readOnly = true)
    public List<LoanView> list(UUID userId) {
        return loans.findByUserIdOrderByCreatedAtAscIdAsc(userId).stream()
                .map(loan -> toView(loan, schedule(userId, loan.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public LoanView get(UUID userId, UUID loanId) {
        return toView(require(userId, loanId), schedule(userId, loanId));
    }

    @Transactional(readOnly = true)
    public List<ScheduledInstalment> scheduleOf(UUID userId, UUID loanId) {
        require(userId, loanId);
        return schedule(userId, loanId);
    }

    /** Matches every instalment against recorded debits as of today (India). */
    @Transactional(readOnly = true)
    public LoanStatusView status(UUID userId, UUID loanId) {
        return status(userId, require(userId, loanId), TimeZones.todayInIndia(clock));
    }

    /**
     * Unpaid EMIs due from {@code today} to the end of its month, across all loans: what safe-to-spend holds back.
     * Instalments already matched to a debit (including an early one) are excluded.
     *
     * <p>Only a bounded window is read and matched: debits dated from the first of the month minus
     * {@link EmiMatcher#DAYS_BEFORE_DUE} (the earliest a debit can pay an instalment due this month) to today, and
     * the instalments that could use such a debit: due from that date minus {@link EmiMatcher#DAYS_AFTER_DUE} to the
     * end of the month. All loans are matched in one pass, so one debit never pays two loans' EMIs.
     */
    @Transactional(readOnly = true)
    public Money upcomingUnpaidThisMonth(UUID userId, LocalDate today, java.util.Currency currency) {
        Objects.requireNonNull(userId, "userId");
        LocalDate monthEnd = YearMonth.from(today).atEndOfMonth();
        LocalDate debitsFrom = today.withDayOfMonth(1).minusDays(EmiMatcher.DAYS_BEFORE_DUE);
        LocalDate instalmentsFrom = debitsFrom.minusDays(EmiMatcher.DAYS_AFTER_DUE);
        List<Loan> userLoans = loans.findByUserIdOrderByCreatedAtAscIdAsc(userId);
        Map<UUID, List<ScheduledInstalment>> windows = new LinkedHashMap<>();
        for (Loan loan : userLoans) {
            List<ScheduledInstalment> inWindow = schedule(userId, loan).stream()
                    .filter(row -> !row.dueDate().isBefore(instalmentsFrom) && !row.dueDate().isAfter(monthEnd))
                    .toList();
            if (!inWindow.isEmpty()) {
                windows.put(loan.getId(), inWindow);
            }
        }
        Money total = Money.zero(currency);
        if (windows.isEmpty()) {
            return total;
        }
        List<TransactionView> expenses = ledger.liveExpenses(userId, debitsFrom, today);
        Map<UUID, List<InstalmentStatus>> matched = EmiMatcher.matchAll(
                loanDebits(userLoans, windows, expenses, debitsFrom, today), today);
        for (Loan loan : userLoans) {
            if (!loan.getCurrency().equals(currency) || !matched.containsKey(loan.getId())) {
                continue;
            }
            for (InstalmentStatus status : matched.get(loan.getId())) {
                LocalDate due = status.instalment().dueDate();
                if (status.status() != Status.PAID && !due.isBefore(today) && !due.isAfter(monthEnd)) {
                    total = total.plus(status.instalment().payment());
                }
            }
        }
        return total;
    }

    /**
     * Simulates a part prepayment right after instalment {@code afterInstalment}; when null, after the instalments
     * already due (on or before today), capped at n - 1. Facts only: interest and months saved.
     */
    @Transactional(readOnly = true)
    public PrepaymentResult simulatePrepayment(UUID userId, UUID loanId, Money prepayment, Integer afterInstalment) {
        Loan loan = require(userId, loanId);
        if (prepayment == null || !prepayment.currency().equals(loan.getCurrency())) {
            throw new DomainValidationException("Prepayment must be in the loan's currency.");
        }
        List<ScheduledInstalment> rows = schedule(userId, loanId);
        int after = afterInstalment != null ? afterInstalment
                : Math.min(dueOnOrBefore(rows, TimeZones.todayInIndia(clock)), rows.size() - 1);
        return PrepaymentSimulator.simulate(rows, loan.getAnnualRatePercent(), after, prepayment);
    }

    /**
     * Matches all of the user's loans together (one debit pays at most one instalment of any loan) and returns the
     * requested loan's status. Debits are read once, from the earliest first due date minus the matching window to
     * today (or to the last date any instalment could still be paid, if that is earlier).
     */
    private LoanStatusView status(UUID userId, Loan loan, LocalDate today) {
        List<Loan> userLoans = new ArrayList<>(loans.findByUserIdOrderByCreatedAtAscIdAsc(userId));
        if (userLoans.stream().noneMatch(other -> other.getId().equals(loan.getId()))) {
            userLoans.add(loan);
        }
        Map<UUID, List<ScheduledInstalment>> schedules = new LinkedHashMap<>();
        LocalDate from = null;
        LocalDate lastPossible = null;
        for (Loan each : userLoans) {
            List<ScheduledInstalment> rows = schedule(userId, each);
            if (rows.isEmpty()) {
                continue;
            }
            schedules.put(each.getId(), rows);
            LocalDate first = rows.get(0).dueDate().minusDays(EmiMatcher.DAYS_BEFORE_DUE);
            LocalDate last = rows.get(rows.size() - 1).dueDate().plusDays(EmiMatcher.DAYS_AFTER_DUE);
            from = from == null || first.isBefore(from) ? first : from;
            lastPossible = lastPossible == null || last.isAfter(lastPossible) ? last : lastPossible;
        }
        List<ScheduledInstalment> rows = schedules.getOrDefault(loan.getId(), List.of());
        List<TransactionView> expenses = List.of();
        LocalDate to = null;
        if (from != null) {
            to = lastPossible.isBefore(today) ? lastPossible : today;
            if (!from.isAfter(to)) {
                expenses = ledger.liveExpenses(userId, from, to);
            }
        }
        List<InstalmentStatus> statuses = EmiMatcher.matchAll(loanDebits(userLoans, schedules, expenses, from, to), today)
                .getOrDefault(loan.getId(), List.of());
        int due = dueOnOrBefore(rows, today);
        Money outstanding = due == 0 ? loan.getPrincipal() : rows.get(due - 1).closingBalance();
        int paid = (int) statuses.stream().filter(s -> s.status() == Status.PAID).count();
        List<InstalmentStatus> missed = statuses.stream().filter(s -> s.status() == Status.MISSED).toList();
        return new LoanStatusView(toView(loan, rows), today, outstanding, due, paid, statuses, missed);
    }

    /**
     * Builds the matcher input: for each loan with instalments in {@code schedules}, the debits dated
     * {@code from..to} (inclusive) from the loan's account, or from any account when the loan has none.
     */
    private static List<LoanDebits> loanDebits(List<Loan> userLoans, Map<UUID, List<ScheduledInstalment>> schedules,
                                               List<TransactionView> expenses, LocalDate from, LocalDate to) {
        List<LoanDebits> result = new ArrayList<>();
        for (Loan loan : userLoans) {
            List<ScheduledInstalment> rows = schedules.get(loan.getId());
            if (rows == null) {
                continue;
            }
            List<Debit> debits = new ArrayList<>();
            for (TransactionView expense : expenses) {
                boolean inRange = !expense.date().isBefore(from) && !expense.date().isAfter(to);
                if (inRange && (loan.getAccountId() == null || loan.getAccountId().equals(expense.accountId()))) {
                    debits.add(new Debit(expense.id(), expense.date(), expense.amount()));
                }
            }
            result.add(new LoanDebits(loan.getId(), rows, debits));
        }
        return result;
    }

    private static int dueOnOrBefore(List<ScheduledInstalment> rows, LocalDate today) {
        return (int) rows.stream().filter(row -> !row.dueDate().isAfter(today)).count();
    }

    private List<ScheduledInstalment> schedule(UUID userId, UUID loanId) {
        return schedule(userId, require(userId, loanId));
    }

    private List<ScheduledInstalment> schedule(UUID userId, Loan loan) {
        return instalments.findByUserIdAndLoanIdOrderByInstalmentNoAsc(userId, loan.getId()).stream()
                .map(row -> row.toScheduled(loan.getCurrency()))
                .toList();
    }

    /** Required, within {@link SupportedDates}, and from 50 years before to 10 years after today (India). */
    private void requireFirstDueDate(LocalDate firstDueDate) {
        if (firstDueDate == null) {
            throw new DomainValidationException("First due date is required.");
        }
        SupportedDates.require(firstDueDate, "First due date");
        LocalDate today = TimeZones.todayInIndia(clock);
        if (firstDueDate.isBefore(today.minusYears(MAX_YEARS_IN_PAST))
                || firstDueDate.isAfter(today.plusYears(MAX_YEARS_IN_FUTURE))) {
            throw new DomainValidationException("First due date must be within " + MAX_YEARS_IN_PAST
                    + " years before and " + MAX_YEARS_IN_FUTURE + " years after today.");
        }
    }

    private Loan require(UUID userId, UUID loanId) {
        Objects.requireNonNull(userId, "userId");
        return loans.findByIdAndUserId(loanId, userId).orElseThrow(() -> new NotFoundException("Loan"));
    }

    private static LoanView toView(Loan loan, List<ScheduledInstalment> rows) {
        Money interest = Money.sum(rows.stream().map(ScheduledInstalment::interest).toList(), loan.getCurrency());
        return new LoanView(loan.getId(), loan.getName(), loan.getPrincipal(), loan.getAnnualRatePercent(),
                loan.getTenureMonths(), loan.getFirstDueDate(), loan.getEmi(), loan.getAccountId(), interest,
                loan.getPrincipal().plus(interest), loan.getVersion());
    }

    private static String requireName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new DomainValidationException("Loan name must be 1 to " + MAX_NAME_LENGTH + " characters.");
        }
        return trimmed;
    }
}
