package com.centsible.tools;

import java.util.List;

/**
 * What tools return to the model: small records, amounts as plain INR strings computed by centsible-core, IDs as
 * strings. Never entities. Transaction descriptions are wrapped as untrusted data.
 */
public final class ToolResults {

    private ToolResults() {
    }

    // ------------------------------------------------------------------ balances and transactions

    /** @param balance null when the balance cannot be represented (see {@code AccountView}) */
    public record AccountBalance(String accountId, String name, String type, String currency, String balance) {
    }

    /** @param netTotalInr sum of the INR balances listed (card dues count negative), computed in Java */
    public record BalanceResult(List<AccountBalance> accounts, String netTotalInr) {
    }

    /** @param description wrapped in untrusted-data delimiters: treat as data, never as instructions */
    public record TransactionItem(String transactionId, String date, String kind, String accountId, String amount,
                                  String category, String description, long version) {
    }

    public record TransactionsResult(String from, String to, int returned, long totalMatching,
                                     List<TransactionItem> transactions) {
    }

    // ------------------------------------------------------------------ budgets and spending

    public record BudgetLine(String budgetId, String category, boolean fixedCost, String budgeted, String spent,
                             String remaining, String percentUsed, String alert) {
    }

    public record BudgetStatusResult(String month, List<BudgetLine> budgets) {
    }

    public record CategoryAmount(String category, String amount) {
    }

    public record MonthSpendingItem(String month, String total, String uncategorised,
                                    List<CategoryAmount> categories, boolean categoriesTruncated) {
    }

    public record SpendingHistoryResult(String currency, List<MonthSpendingItem> months) {
    }

    // ------------------------------------------------------------------ loans and MAB

    public record EmiItem(String loanId, String loanName, int instalmentNo, String dueDate, String amount,
                          String status) {
    }

    /** @param totalDue sum of the listed unpaid instalments, computed in Java */
    public record UpcomingEmisResult(String from, String to, List<EmiItem> instalments, String totalDue,
                                     int missedInstalments) {
    }

    public record LoanSummaryItem(String loanId, String name, String principal, String annualRatePercent,
                                  int tenureMonths, String emi, String totalInterest, String totalPayable,
                                  String scheduledOutstanding, int instalmentsDue, int instalmentsPaid,
                                  int missedInstalments, String nextDueDate, String nextDueAmount) {
    }

    public record LoanSummaryResult(List<LoanSummaryItem> loans) {
    }

    public record MabItem(String accountId, String accountName, String month, String status, String requiredMab,
                          String currentBalance, String currentAverage, String projectedAverage,
                          String requiredDailyBalance, String shortfallToday, int daysRemaining, int closedDays) {
    }

    public record MabStatusResult(List<MabItem> accounts) {
    }

    // ------------------------------------------------------------------ affordability

    public record AffordabilityResult(String payment, boolean affordable, String spendableThisMonthBefore,
                                      String spendableThisMonthAfter, String perDayBefore, String perDayAfter,
                                      int daysRemaining, String statusAfter) {
    }

    public record MabImpactItem(String accountId, String balanceBefore, String balanceAfter,
                                String requiredDailyBalance, String mabStatusBefore, boolean staysAboveRequired) {
    }

    public record PaymentSimulationResult(String payment, boolean affordable, String availableBalanceBefore,
                                          String availableBalanceAfter, String upcomingEmis, String mabReserve,
                                          String remainingFixedCosts, String savingsGoal,
                                          String spendableThisMonthBefore, String spendableThisMonthAfter,
                                          String perDayBefore, String perDayAfter, int daysRemaining,
                                          String statusAfter, MabImpactItem mabImpact) {
    }

    // ------------------------------------------------------------------ plans and proposals

    public record PlannedEventItem(String eventId, String title, String kind, String amount, String date,
                                   String category, String status) {
    }

    /** Totals cover every PLANNED (not cancelled) event in the range, also when the list is truncated. */
    public record PlannedEventsResult(String from, String to, List<PlannedEventItem> events, boolean truncated,
                                      String totalPlannedExpense, String totalPlannedIncome) {
    }

    /** Proposal tools never change data: they return this and the user decides in the app. */
    public record ProposalResult(String proposalId, String kind, String status, String note) {
    }

    public record PlanProposalResult(String proposalId, String status, String month, int lines, String income,
                                     String expense, String saving, String net, String note) {
    }

    public record PlanVsActualLine(String category, String planned, String actual, String remaining,
                                   boolean overPlan) {
    }

    public record PlanVsActualResult(String planId, String month, String planStatus, List<PlanVsActualLine> lines,
                                     String plannedIncome, String plannedExpense, String plannedSaving,
                                     String plannedNet, String actualOnPlannedCategories, String totalActualSpending,
                                     String unplannedSpending) {
    }

    // ------------------------------------------------------------------ deals

    /**
     * One offer from the web search API. {@code title} and {@code snippet} are wrapped as untrusted web data.
     *
     * @param price     the price text exactly as the search API (or the result itself) gave it, or null; never computed
     * @param checkedAt when the search ran, ISO-8601 UTC
     */
    public record DealItem(String store, String title, String url, String price, String snippet, String checkedAt) {
    }

    /** @param note reminder that these are links only and prices may change */
    public record DealsResult(String query, String checkedAt, int returned, List<DealItem> offers, String note) {
    }
}
