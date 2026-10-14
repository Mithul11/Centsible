package com.centsible.tools;

import org.springframework.ai.chat.model.ToolContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** One valid-looking invocation per tool, keyed by tool name, for tests that must cover every tool. */
final class ToolCalls {

    static final String ID = "00000000-0000-0000-0000-000000000007";

    private ToolCalls() {
    }

    static Map<String, BiFunction<FinanceTools, ToolContext, Object>> all() {
        Map<String, BiFunction<FinanceTools, ToolContext, Object>> calls = new LinkedHashMap<>();
        calls.put(ToolNames.GET_BALANCE, (t, c) -> t.getBalance(null, c));
        calls.put(ToolNames.SEARCH_TRANSACTIONS, (t, c) -> t.searchTransactions(null, null, null, null, null, null,
                null, c));
        calls.put(ToolNames.GET_BUDGET_STATUS, (t, c) -> t.getBudgetStatus(null, c));
        calls.put(ToolNames.GET_SPENDING_HISTORY, (t, c) -> t.getSpendingHistory(null, null, c));
        calls.put(ToolNames.GET_UPCOMING_EMIS, (t, c) -> t.getUpcomingEmis(null, c));
        calls.put(ToolNames.GET_LOAN_SUMMARY, (t, c) -> t.getLoanSummary(null, c));
        calls.put(ToolNames.GET_MAB_STATUS, (t, c) -> t.getMabStatus(null, null, c));
        calls.put(ToolNames.SIMULATE_PAYMENT, (t, c) -> t.simulatePayment("1000", null, c));
        calls.put(ToolNames.CHECK_AFFORDABILITY, (t, c) -> t.checkAffordability("1000", c));
        calls.put(ToolNames.ADD_PLANNED_EVENT, (t, c) -> t.addPlannedEvent("Premium", "EXPENSE", "18000",
                "2027-01-15", null, null, c));
        calls.put(ToolNames.LIST_PLANNED_EVENTS, (t, c) -> t.listPlannedEvents(null, null, c));
        calls.put(ToolNames.PROPOSE_CATEGORIES, (t, c) -> t.proposeCategories(
                List.of(new FinanceTools.CategoryChange(ID, "Groceries")), c));
        calls.put(ToolNames.PROPOSE_MONTHLY_PLAN, (t, c) -> t.proposeMonthlyPlan("2026-11",
                List.of(new FinanceTools.PlanLineInput("INCOME", "Salary", "100000")), null, c));
        calls.put(ToolNames.GET_PLAN_VS_ACTUAL, (t, c) -> t.getPlanVsActual(null, c));
        return calls;
    }
}
