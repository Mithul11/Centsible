package com.centsible.tools;

import com.centsible.core.auth.Scope;
import com.centsible.tools.context.ScopeBasedToolCallAuthorizer;
import com.centsible.tools.context.ToolCallAuthorizer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static com.centsible.tools.ToolNames.ADD_PLANNED_EVENT;
import static com.centsible.tools.ToolNames.CHECK_AFFORDABILITY;
import static com.centsible.tools.ToolNames.GET_BALANCE;
import static com.centsible.tools.ToolNames.GET_BUDGET_STATUS;
import static com.centsible.tools.ToolNames.GET_LOAN_SUMMARY;
import static com.centsible.tools.ToolNames.GET_MAB_STATUS;
import static com.centsible.tools.ToolNames.GET_PLAN_VS_ACTUAL;
import static com.centsible.tools.ToolNames.GET_SPENDING_HISTORY;
import static com.centsible.tools.ToolNames.GET_UPCOMING_EMIS;
import static com.centsible.tools.ToolNames.LIST_PLANNED_EVENTS;
import static com.centsible.tools.ToolNames.PROPOSE_CATEGORIES;
import static com.centsible.tools.ToolNames.PROPOSE_MONTHLY_PLAN;
import static com.centsible.tools.ToolNames.SEARCH_TRANSACTIONS;
import static com.centsible.tools.ToolNames.SIMULATE_PAYMENT;
import static com.centsible.tools.ToolNames.WEB_SEARCH_DEALS;

/**
 * The single tool → required scopes map. {@code FinanceTools} checks it on every call, and the guardrail's
 * {@link ToolCallAuthorizer} (from {@link #authorizer()}) checks it for every tool offered to or requested by the
 * model. A tool missing from this map is denied everywhere.
 *
 * <p>Scopes follow the REST API: reads of plans and planned events need {@code plan:write} (as
 * {@code GET /api/plans} does), loans and MAB need {@code loan:read}, and every proposal-creating tool needs the
 * write scope of the area it proposes to change, although the tool itself only stores a PENDING proposal.
 */
public final class ToolScopes {

    private static final Map<String, Set<Scope>> REQUIRED;

    static {
        Map<String, Set<Scope>> map = new LinkedHashMap<>();
        map.put(GET_BALANCE, Set.of(Scope.TXN_READ));
        map.put(SEARCH_TRANSACTIONS, Set.of(Scope.TXN_READ));
        map.put(GET_SPENDING_HISTORY, Set.of(Scope.TXN_READ));
        map.put(GET_BUDGET_STATUS, Set.of(Scope.BUDGET_READ));
        map.put(CHECK_AFFORDABILITY, Set.of(Scope.BUDGET_READ));
        map.put(GET_UPCOMING_EMIS, Set.of(Scope.LOAN_READ));
        map.put(GET_LOAN_SUMMARY, Set.of(Scope.LOAN_READ));
        map.put(GET_MAB_STATUS, Set.of(Scope.LOAN_READ));
        map.put(SIMULATE_PAYMENT, Set.of(Scope.TXN_READ, Scope.LOAN_READ));
        map.put(LIST_PLANNED_EVENTS, Set.of(Scope.PLAN_WRITE));
        map.put(ADD_PLANNED_EVENT, Set.of(Scope.PLAN_WRITE));
        map.put(PROPOSE_MONTHLY_PLAN, Set.of(Scope.PLAN_WRITE));
        map.put(GET_PLAN_VS_ACTUAL, Set.of(Scope.PLAN_WRITE, Scope.TXN_READ));
        map.put(PROPOSE_CATEGORIES, Set.of(Scope.TXN_READ, Scope.TXN_WRITE));
        map.put(WEB_SEARCH_DEALS, Set.of(Scope.DEALS_SEARCH));
        REQUIRED = java.util.Collections.unmodifiableMap(map);
    }

    private static final ToolCallAuthorizer AUTHORIZER = new ScopeBasedToolCallAuthorizer(REQUIRED);

    private ToolScopes() {
    }

    /** Tool name → scopes the agent must hold, in a stable order. */
    public static Map<String, Set<Scope>> required() {
        return REQUIRED;
    }

    /** The authorizer over {@link #required()}; fails closed for unknown tools. */
    public static ToolCallAuthorizer authorizer() {
        return AUTHORIZER;
    }
}
