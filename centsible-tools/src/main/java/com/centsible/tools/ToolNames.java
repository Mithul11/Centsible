package com.centsible.tools;

/** Tool names as the model sees them. One constant per {@code FinanceTools} method. */
public final class ToolNames {

    public static final String GET_BALANCE = "get_balance";
    public static final String SEARCH_TRANSACTIONS = "search_transactions";
    public static final String GET_BUDGET_STATUS = "get_budget_status";
    public static final String GET_SPENDING_HISTORY = "get_spending_history";
    public static final String GET_UPCOMING_EMIS = "get_upcoming_emis";
    public static final String GET_LOAN_SUMMARY = "get_loan_summary";
    public static final String GET_MAB_STATUS = "get_mab_status";
    public static final String SIMULATE_PAYMENT = "simulate_payment";
    public static final String CHECK_AFFORDABILITY = "check_affordability";
    public static final String ADD_PLANNED_EVENT = "add_planned_event";
    public static final String LIST_PLANNED_EVENTS = "list_planned_events";
    public static final String PROPOSE_CATEGORIES = "propose_categories";
    public static final String PROPOSE_MONTHLY_PLAN = "propose_monthly_plan";
    public static final String GET_PLAN_VS_ACTUAL = "get_plan_vs_actual";
    /** In {@code DealsTools}: web search for product offers (links only). */
    public static final String WEB_SEARCH_DEALS = "web_search_deals";

    private ToolNames() {
    }
}
