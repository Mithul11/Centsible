package com.centsible.app.planning;

import com.centsible.app.ledger.LedgerDtos;
import com.centsible.app.web.InvalidRequestException;
import com.centsible.app.web.SupportedDate;
import com.centsible.core.budget.BudgetProgress;
import com.centsible.core.budget.BudgetService.BudgetView;
import com.centsible.core.goal.GoalCalculator;
import com.centsible.core.goal.GoalCalculator.GoalProgress;
import com.centsible.core.goal.GoalService.ContributionView;
import com.centsible.core.goal.GoalService.GoalView;
import com.centsible.core.loan.EmiMatcher.InstalmentStatus;
import com.centsible.core.loan.LoanService.LoanStatusView;
import com.centsible.core.loan.LoanService.LoanView;
import com.centsible.core.loan.PrepaymentSimulator.PrepaymentResult;
import com.centsible.core.loan.ScheduledInstalment;
import com.centsible.core.mab.MabCalculator.DailyClosing;
import com.centsible.core.mab.MabCalculator.MabResult;
import com.centsible.core.mab.MabService.MabView;
import com.centsible.core.mab.MabService.RequirementView;
import com.centsible.core.money.Money;
import com.centsible.core.plan.MonthlyPlan;
import com.centsible.core.plan.PlanLine;
import com.centsible.core.plan.PlanService.EventView;
import com.centsible.core.plan.PlanService.PlanView;
import com.centsible.core.plan.PlannedEvent;
import com.centsible.core.recurring.RecurringDetector.RecurringExpense;
import com.centsible.core.safespend.SafeToSpendService.SafeToSpendView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/**
 * Requests and responses for budgets, goals, loans, MAB, recurring expenses, safe-to-spend and plans. Amounts travel
 * as decimal strings, never JSON numbers. Every amount here is computed in Java; responses only format it.
 */
public final class PlanningDtos {

    public static final String AMOUNT = LedgerDtos.AMOUNT_PATTERN;
    public static final String SIGNED_AMOUNT = LedgerDtos.SIGNED_AMOUNT_PATTERN;
    public static final String MONTH = "^\\d{4}-(0[1-9]|1[0-2])$";
    public static final String RATE = "^\\d{1,3}(\\.\\d{1,4})?$";
    private static final String AMOUNT_MESSAGE = "must be a decimal string with at most 4 decimal places";

    private PlanningDtos() {
    }

    static String text(Money money) {
        return money == null ? null : money.toPlainString();
    }

    /** {@code null} or blank gives {@code fallback}; otherwise {@code yyyy-MM}. */
    static YearMonth month(String value, YearMonth fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        if (!value.matches(MONTH)) {
            throw new InvalidRequestException("month must be in the form yyyy-MM.");
        }
        try {
            return YearMonth.parse(value);
        } catch (DateTimeParseException e) {
            throw new InvalidRequestException("month must be in the form yyyy-MM.");
        }
    }

    static Money inr(String amount) {
        return LedgerDtos.money(amount, Money.INR);
    }

    static Money money(String amount, String currency) {
        return LedgerDtos.money(amount, LedgerDtos.currency(currency));
    }

    // ------------------------------------------------------------------ budgets

    public record CreateBudgetRequest(@NotBlank @Size(max = 64) String category,
                                      @NotNull @Pattern(regexp = MONTH) String month,
                                      @NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String amount,
                                      boolean fixedCost) {
    }

    public record UpdateBudgetRequest(@NotNull @PositiveOrZero Long expectedVersion,
                                      @NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String amount,
                                      boolean fixedCost) {
    }

    /**
     * @param percentUsed spent / budget * 100 at 2 decimals (HALF_EVEN)
     * @param alert       NONE, NEAR_LIMIT (80% or more) or LIMIT_REACHED (100% or more), decided on the exact ratio
     */
    public record BudgetResponse(UUID id, String category, String month, String currency, boolean fixedCost,
                                 String budgeted, String spent, String remaining, String percentUsed,
                                 BudgetProgress.Alert alert, boolean overBudget, long version) {
        static BudgetResponse from(BudgetView view) {
            BudgetProgress p = view.progress();
            return new BudgetResponse(view.id(), view.category(), view.month().toString(),
                    p.budgeted().currency().getCurrencyCode(), view.fixedCost(), text(p.budgeted()), text(p.spent()),
                    text(p.remaining()), p.percentUsed().toPlainString(), p.alert(), p.overBudget(), view.version());
        }
    }

    // ------------------------------------------------------------------ goals

    public record CreateGoalRequest(@NotBlank @Size(max = 100) String name,
                                    @NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String targetAmount,
                                    @Pattern(regexp = LedgerDtos.CURRENCY_PATTERN) String currency,
                                    @NotNull @SupportedDate LocalDate targetDate) {
    }

    public record UpdateGoalRequest(@NotNull @PositiveOrZero Long expectedVersion,
                                    @NotBlank @Size(max = 100) String name,
                                    @NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String targetAmount,
                                    @NotNull @SupportedDate LocalDate targetDate) {
    }

    /** @param amount signed; negative for a withdrawal. In the goal's currency. */
    public record ContributionRequest(@NotNull @Pattern(regexp = SIGNED_AMOUNT, message = AMOUNT_MESSAGE) String amount,
                                      @SupportedDate LocalDate date,
                                      @Size(max = 200) String note) {
    }

    public record ContributionResponse(UUID id, UUID goalId, String amount, String currency, LocalDate date,
                                       String note, Instant createdAt) {
        static ContributionResponse from(ContributionView view) {
            return new ContributionResponse(view.id(), view.goalId(), text(view.amount()),
                    view.amount().currency().getCurrencyCode(), view.date(), view.note(), view.createdAt());
        }
    }

    /**
     * @param monthsRemaining  calendar months from this month to the target month, both inclusive
     * @param requiredMonthly  (target - saved before this month) / monthsRemaining
     * @param stillToSaveThisMonth requiredMonthly minus this month's contributions, never below zero
     */
    public record GoalResponse(UUID id, String name, String currency, String targetAmount, LocalDate targetDate,
                               String saved, String remaining, String percentSaved, int monthsRemaining,
                               String requiredMonthly, String contributedThisMonth, String stillToSaveThisMonth,
                               GoalCalculator.Status status, Instant createdAt, long version, boolean archived,
                               Instant archivedAt) {
        static GoalResponse from(GoalView view) {
            GoalProgress p = view.progress();
            return new GoalResponse(view.id(), view.name(), p.target().currency().getCurrencyCode(), text(p.target()),
                    p.targetDate(), text(p.saved()), text(p.remaining()), p.percentSaved().toPlainString(),
                    p.monthsRemaining(), text(p.requiredMonthly()), text(p.contributedThisMonth()),
                    text(p.stillToSaveThisMonth()), p.status(), view.createdAt(),
                    view.version(), view.archived(), view.archivedAt());
        }
    }

    // ------------------------------------------------------------------ loans

    /**
     * @param annualRatePercent e.g. {@code "9"} or {@code "8.65"}; 0 for an interest-free loan
     * @param accountId         optional: the account the EMI is debited from
     */
    public record CreateLoanRequest(@NotBlank @Size(max = 100) String name,
                                    @NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String principal,
                                    @Pattern(regexp = LedgerDtos.CURRENCY_PATTERN) String currency,
                                    @NotNull @Pattern(regexp = RATE) String annualRatePercent,
                                    @NotNull @Min(1) @Max(600) Integer tenureMonths,
                                    @NotNull @SupportedDate LocalDate firstDueDate,
                                    UUID accountId) {
    }

    public record LoanResponse(UUID id, String name, String currency, String principal, String annualRatePercent,
                               int tenureMonths, LocalDate firstDueDate, String emi, UUID accountId,
                               String totalInterest, String totalPayable, long version) {
        static LoanResponse from(LoanView view) {
            return new LoanResponse(view.id(), view.name(), view.principal().currency().getCurrencyCode(),
                    text(view.principal()), view.annualRatePercent().stripTrailingZeros().toPlainString(),
                    view.tenureMonths(), view.firstDueDate(), text(view.emi()), view.accountId(),
                    text(view.totalInterest()), text(view.totalPayable()), view.version());
        }
    }

    public record InstalmentResponse(int number, LocalDate dueDate, String openingBalance, String payment,
                                     String principal, String interest, String closingBalance, String status,
                                     UUID matchedTransactionId) {
        static InstalmentResponse from(ScheduledInstalment row) {
            return new InstalmentResponse(row.number(), row.dueDate(), text(row.openingBalance()), text(row.payment()),
                    text(row.principal()), text(row.interest()), text(row.closingBalance()), null, null);
        }

        static InstalmentResponse from(InstalmentStatus status) {
            ScheduledInstalment row = status.instalment();
            return new InstalmentResponse(row.number(), row.dueDate(), text(row.openingBalance()), text(row.payment()),
                    text(row.principal()), text(row.interest()), text(row.closingBalance()), status.status().name(),
                    status.matchedDebit() == null ? null : status.matchedDebit().transactionId());
        }
    }

    /** @param warnings one line per missed EMI (no matching debit after the due date plus grace) */
    public record LoanStatusResponse(LoanResponse loan, LocalDate asOf, String scheduledOutstanding,
                                     int instalmentsDue, int instalmentsPaid, List<String> warnings,
                                     List<InstalmentResponse> instalments) {
        static LoanStatusResponse from(LoanStatusView view) {
            List<String> warnings = view.missed().stream()
                    .map(m -> "EMI " + m.instalment().number() + " of " + text(m.instalment().payment()) + " due on "
                            + m.instalment().dueDate() + " has no matching debit.")
                    .toList();
            return new LoanStatusResponse(LoanResponse.from(view.loan()), view.asOf(), text(view.scheduledOutstanding()),
                    view.instalmentsDue(), view.instalmentsPaid(), warnings,
                    view.instalments().stream().map(InstalmentResponse::from).toList());
        }
    }

    /** @param afterInstalment apply the prepayment right after this instalment; default: instalments already due */
    public record PrepaymentRequest(@NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String amount,
                                    @Min(0) @Max(599) Integer afterInstalment) {
    }

    /** Computed facts only: what changes if the EMI is kept and the tenure shortens. */
    public record PrepaymentResponse(String outstandingBefore, String appliedPrepayment, String emi,
                                     int baselineMonths, String baselineInterest, int newMonths, String newInterest,
                                     String interestSaved, int monthsSaved) {
        static PrepaymentResponse from(PrepaymentResult r) {
            return new PrepaymentResponse(text(r.outstandingBefore()), text(r.appliedPrepayment()), text(r.emi()),
                    r.baselineMonths(), text(r.baselineInterest()), r.newMonths(), text(r.newInterest()),
                    text(r.interestSaved()), r.monthsSaved());
        }
    }

    // ------------------------------------------------------------------ MAB

    public record MabRequirementRequest(@NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String requiredMab) {
    }

    public record MabRequirementResponse(UUID accountId, String requiredMab, long version) {
        static MabRequirementResponse from(RequirementView view) {
            return new MabRequirementResponse(view.accountId(), text(view.requiredMab()), view.version());
        }
    }

    public record DailyClosingResponse(LocalDate date, String balance, boolean isFinal) {
        static DailyClosingResponse from(DailyClosing closing) {
            return new DailyClosingResponse(closing.date(), text(closing.balance()), closing.isFinal());
        }
    }

    /**
     * @param requiredDailyBalance (requiredMab x daysInMonth - sumOfClosingBalancesSoFar) / daysRemaining; null once
     *                             the month is over, 0 when already secured
     */
    public record MabResponse(UUID accountId, String accountName, String month, LocalDate asOf, String requiredMab,
                              int daysInMonth, int closedDays, int daysRemaining, String sumOfClosingBalancesSoFar,
                              String currentBalance, String currentAverage, String projectedAverage,
                              String requiredDailyBalance, String shortfallToday, String status,
                              List<DailyClosingResponse> dailyClosings) {
        static MabResponse from(MabView view) {
            MabResult r = view.result();
            return new MabResponse(view.accountId(), view.accountName(), r.month().toString(), r.asOf(),
                    text(r.requiredMab()), r.daysInMonth(), r.closedDays(), r.daysRemaining(),
                    text(r.sumOfClosingBalancesSoFar()), text(r.currentBalance()), text(r.currentAverage()),
                    text(r.projectedAverage()), text(r.requiredDailyBalance()), text(r.shortfallToday()),
                    r.status().name(), r.dailyClosings().stream().map(DailyClosingResponse::from).toList());
        }
    }

    // ------------------------------------------------------------------ recurring and safe to spend

    public record RecurringExpenseResponse(String key, String category, int occurrences, LocalDate firstDate,
                                           LocalDate lastDate, String lastAmount, String typicalAmount,
                                           LocalDate nextExpectedDate, String nextExpectedAmount, String currency,
                                           List<UUID> transactionIds) {
        static RecurringExpenseResponse from(RecurringExpense r) {
            return new RecurringExpenseResponse(r.key(), r.category(), r.occurrences(), r.firstDate(), r.lastDate(),
                    text(r.lastAmount()), text(r.typicalAmount()), r.nextExpectedDate(), text(r.nextExpectedAmount()),
                    r.typicalAmount().currency().getCurrencyCode(), r.transactionIds());
        }
    }

    /**
     * @param perDay   spendable / daysRemaining (4 decimals, HALF_EVEN); may be negative
     * @param shortfall true when the month's commitments exceed the available balance; never clamped
     */
    public record SafeToSpendResponse(LocalDate today, int daysRemaining, String currency, String availableBalance,
                                      String upcomingEmis, String mabReserve, String remainingFixedCosts,
                                      String savingsGoal, String spendableThisMonth, String perDay, String status,
                                      boolean shortfall, List<UUID> includedAccounts) {
        static SafeToSpendResponse from(SafeToSpendView view) {
            var r = view.result();
            var in = r.inputs();
            return new SafeToSpendResponse(r.today(), r.daysRemaining(),
                    in.availableBalance().currency().getCurrencyCode(), text(in.availableBalance()),
                    text(in.upcomingEmis()), text(in.mabReserve()), text(in.remainingFixedCosts()),
                    text(in.savingsGoal()), text(r.spendableThisMonth()), text(r.perDay()), r.status().name(),
                    r.shortfall(), view.includedAccounts());
        }
    }

    // ------------------------------------------------------------------ planned events and plans

    public record PlannedEventRequest(@NotBlank @Size(max = 100) String title,
                                      @NotNull PlannedEvent.Kind kind,
                                      @NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String amount,
                                      @Pattern(regexp = LedgerDtos.CURRENCY_PATTERN) String currency,
                                      @NotNull @SupportedDate LocalDate date,
                                      @Size(max = 64) String category,
                                      @Size(max = 200) String note) {
    }

    public record UpdatePlannedEventRequest(@NotNull @PositiveOrZero Long expectedVersion,
                                            @NotNull @Valid PlannedEventRequest event) {
    }

    public record VersionRequest(@NotNull @PositiveOrZero Long expectedVersion) {
    }

    /** For idempotent state changes (discard, archive): the version is checked only when it is sent. */
    public record OptionalVersionRequest(@PositiveOrZero Long expectedVersion) {

        static Long of(OptionalVersionRequest request) {
            return request == null ? null : request.expectedVersion();
        }
    }

    public record PlannedEventResponse(UUID id, String title, PlannedEvent.Kind kind, String amount, String currency,
                                       LocalDate date, String category, String note, PlannedEvent.Status status,
                                       Instant createdAt, Instant updatedAt, long version) {
        static PlannedEventResponse from(EventView view) {
            return new PlannedEventResponse(view.id(), view.title(), view.kind(), text(view.amount()),
                    view.amount().currency().getCurrencyCode(), view.date(), view.category(), view.note(),
                    view.status(), view.createdAt(), view.updatedAt(), view.version());
        }
    }

    public record PlanLineRequest(@NotNull PlanLine.Kind kind,
                                  @NotBlank @Size(max = 64) String category,
                                  @NotNull @Pattern(regexp = AMOUNT, message = AMOUNT_MESSAGE) String amount) {
        PlanLine toLine() {
            return new PlanLine(kind, category, inr(amount));
        }
    }

    public record CreatePlanRequest(@NotNull @Pattern(regexp = MONTH) String month,
                                    @Size(max = 500) String note,
                                    @NotNull @Size(max = 100) List<@Valid @NotNull PlanLineRequest> lines) {
    }

    public record UpdatePlanRequest(@NotNull @PositiveOrZero Long expectedVersion,
                                    @Size(max = 500) String note,
                                    @NotNull @Size(max = 100) List<@Valid @NotNull PlanLineRequest> lines) {
    }

    public record PlanLineResponse(PlanLine.Kind kind, String category, String amount) {
    }

    /** @param net income - expense - saving; may be negative */
    public record PlanResponse(UUID id, String month, MonthlyPlan.Status status, String note, String currency,
                               List<PlanLineResponse> lines, String totalIncome, String totalExpense,
                               String totalSaving, String net, Instant createdAt, Instant updatedAt,
                               Instant approvedAt, long version) {
        static PlanResponse from(PlanView view) {
            Currency currency = view.currency();
            return new PlanResponse(view.id(), view.month().toString(), view.status(), view.note(),
                    currency.getCurrencyCode(),
                    view.lines().stream().map(l -> new PlanLineResponse(l.kind(), l.category(), text(l.amount()))).toList(),
                    text(view.totals().income()), text(view.totals().expense()), text(view.totals().saving()),
                    text(view.totals().net()), view.createdAt(), view.updatedAt(), view.approvedAt(), view.version());
        }
    }
}
