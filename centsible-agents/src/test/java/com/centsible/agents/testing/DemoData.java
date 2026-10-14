package com.centsible.agents.testing;

import com.centsible.core.budget.BudgetProgress;
import com.centsible.core.budget.BudgetService.BudgetView;
import com.centsible.core.budget.SpendingHistory;
import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.ledger.TransactionKind;
import com.centsible.core.ledger.TransactionView;
import com.centsible.core.loan.EmiCalculator;
import com.centsible.core.loan.EmiMatcher;
import com.centsible.core.loan.LoanService.LoanStatusView;
import com.centsible.core.loan.LoanService.LoanView;
import com.centsible.core.loan.ScheduledInstalment;
import com.centsible.core.money.Money;
import com.centsible.core.plan.PlanService.EventView;
import com.centsible.core.plan.PlannedEvent;
import com.centsible.core.seed.DemoDataGenerator;
import com.centsible.core.seed.DemoDataGenerator.DemoDataset;
import com.centsible.core.seed.DemoDataGenerator.DemoTransaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The seeded demo user (DemoDataGenerator, fixed seed, April–September 2026) as core views, plus a demo loan,
 * budgets and one planned event. Every derived number comes from centsible-core code: {@link SpendingHistory},
 * {@link BudgetProgress}, {@link EmiCalculator}, {@link EmiMatcher} and {@link Money} arithmetic. Nothing here is
 * a hand-typed expected value.
 */
public final class DemoData {

    public static final LocalDate TODAY = LocalDate.of(2026, 10, 14);
    public static final Instant NOW = Instant.parse("2026-10-14T06:30:00Z");
    public static final YearMonth FIRST = DemoDataGenerator.DEFAULT_END_MONTH.minusMonths(DemoDataGenerator.MONTHS - 1L);
    public static final YearMonth LAST = DemoDataGenerator.DEFAULT_END_MONTH;

    public static final Map<String, String> BUDGETS = Map.of(
            "Food", "9000.00", "Transport", "3000.00", "Groceries", "8000.00", "Fuel", "4000.00");

    public final DemoDataset dataset = DemoDataGenerator.generate();
    public final UUID accountId = UUID.nameUUIDFromBytes("demo-account".getBytes());
    public final List<TransactionView> views = new ArrayList<>();
    public final List<TransactionView> expenses = new ArrayList<>();
    public final LoanView loan;
    public final List<ScheduledInstalment> schedule;
    public final EventView plannedEvent;

    public DemoData() {
        for (DemoTransaction t : dataset.transactions()) {
            TransactionKind kind = t.direction() == TransactionDirection.DEBIT ? TransactionKind.EXPENSE
                    : TransactionKind.INCOME;
            TransactionView view = new TransactionView(UUID.nameUUIDFromBytes(t.reference().getBytes()), kind,
                    accountId, null, t.amount(), t.date(), t.description(), t.category(), List.of(), List.of(),
                    null, null, NOW, NOW, 0);
            views.add(view);
            if (kind == TransactionKind.EXPENSE) {
                expenses.add(view);
            }
        }
        Money principal = Money.inr("480000.00");
        BigDecimal rate = new BigDecimal("11.00");
        schedule = EmiCalculator.schedule(principal, rate, 48, LocalDate.of(2026, 4, 10));
        Money interest = Money.sum(schedule.stream().map(ScheduledInstalment::interest).toList(), Money.INR);
        Money emi = EmiCalculator.emi(principal, rate, 48);
        loan = new LoanView(UUID.nameUUIDFromBytes("demo-loan".getBytes()), "Northwind Demo Personal Loan", principal,
                rate, 48, LocalDate.of(2026, 4, 10), emi, accountId, interest, principal.plus(interest), 0);
        plannedEvent = new EventView(UUID.nameUUIDFromBytes("demo-event".getBytes()), "Car insurance premium",
                PlannedEvent.Kind.EXPENSE, Money.inr("18000.00"), LocalDate.of(2026, 12, 15), "Insurance", null,
                PlannedEvent.Status.PLANNED, NOW, NOW, 0);
    }

    /** Ledger-derived balance: opening balance plus income minus expenses. */
    public Money balance() {
        Money balance = dataset.openingBalance();
        for (TransactionView v : views) {
            balance = v.kind() == TransactionKind.INCOME ? balance.plus(v.amount()) : balance.minus(v.amount());
        }
        return balance;
    }

    public List<SpendingHistory.MonthSpending> spending(YearMonth last, int months) {
        return SpendingHistory.of(expenses, last.minusMonths(months - 1L), last, Money.INR);
    }

    public SpendingHistory.MonthSpending month(YearMonth month) {
        return spending(month, 1).get(0);
    }

    public Money spentOn(YearMonth month, String category) {
        return month(month).categories().stream().filter(c -> c.category().equalsIgnoreCase(category))
                .map(SpendingHistory.CategoryAmount::amount).findFirst().orElse(Money.zeroInr());
    }

    public List<BudgetView> budgets(YearMonth month) {
        return BUDGETS.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> new BudgetView(UUID.nameUUIDFromBytes((e.getKey() + month).getBytes()), e.getKey(), month,
                        false, BudgetProgress.of(Money.inr(e.getValue()), spentOn(month, e.getKey())), 0))
                .toList();
    }

    public BudgetProgress budget(YearMonth month, String category) {
        return budgets(month).stream().filter(b -> b.category().equals(category)).findFirst().orElseThrow().progress();
    }

    public LoanStatusView loanStatus() {
        List<EmiMatcher.Debit> debits = views.stream()
                .filter(v -> v.description() != null && v.description().contains("LOAN EMI"))
                .map(v -> new EmiMatcher.Debit(v.id(), v.date(), v.amount())).toList();
        List<EmiMatcher.InstalmentStatus> statuses = EmiMatcher.match(schedule, debits, TODAY);
        Money outstanding = loan.principal();
        int due = 0;
        for (ScheduledInstalment s : schedule) {
            if (!s.dueDate().isAfter(TODAY)) {
                outstanding = s.closingBalance();
                due++;
            }
        }
        int paid = (int) statuses.stream().filter(s -> s.status() == EmiMatcher.Status.PAID).count();
        List<EmiMatcher.InstalmentStatus> missed = statuses.stream()
                .filter(s -> s.status() == EmiMatcher.Status.MISSED).toList();
        return new LoanStatusView(loan, TODAY, outstanding, due, paid, statuses, missed);
    }

    /** Unpaid instalments due in [TODAY, TODAY + days], summed with Money. */
    public Money upcomingEmis(int days) {
        LocalDate until = TODAY.plusDays(days);
        return Money.sum(loanStatus().instalments().stream()
                .filter(s -> s.status() != EmiMatcher.Status.PAID && !s.instalment().dueDate().isBefore(TODAY)
                        && !s.instalment().dueDate().isAfter(until))
                .map(s -> s.instalment().payment()).toList(), Money.INR);
    }
}
