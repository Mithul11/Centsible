package com.centsible.agents;

import com.centsible.core.auth.Scope;
import com.centsible.tools.ToolScopes;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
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
 * The minimal scopes and the tool allow-list of each agent. An agent's context for a request holds
 * {@code agentScopes ∩ callerScopes}, and the agent is offered only the tools on its list whose
 * {@link ToolScopes} requirements that context satisfies.
 *
 * <pre>
 * categorizer  txn:read txn:write             search_transactions, propose_categories
 * insights     txn:read budget:read loan:read  read-only tools only
 * planner      txn:read loan:read plan:write   history, loans/MAB, planned events, plan proposals
 * deals        deals:search budget:read        web_search_deals, check_affordability, get_budget_status (no writes)
 * </pre>
 */
public final class AgentScopes {

    private static final Map<AgentKind, Set<Scope>> SCOPES = new EnumMap<>(AgentKind.class);
    private static final Map<AgentKind, List<String>> TOOLS = new EnumMap<>(AgentKind.class);

    static {
        SCOPES.put(AgentKind.CATEGORIZER, EnumSet.of(Scope.TXN_READ, Scope.TXN_WRITE));
        SCOPES.put(AgentKind.INSIGHTS, EnumSet.of(Scope.TXN_READ, Scope.BUDGET_READ, Scope.LOAN_READ));
        SCOPES.put(AgentKind.PLANNER, EnumSet.of(Scope.TXN_READ, Scope.LOAN_READ, Scope.PLAN_WRITE));
        SCOPES.put(AgentKind.DEALS, EnumSet.of(Scope.DEALS_SEARCH, Scope.BUDGET_READ));

        TOOLS.put(AgentKind.CATEGORIZER, List.of(SEARCH_TRANSACTIONS, PROPOSE_CATEGORIES));
        TOOLS.put(AgentKind.INSIGHTS, List.of(GET_BALANCE, SEARCH_TRANSACTIONS, GET_SPENDING_HISTORY,
                GET_BUDGET_STATUS, CHECK_AFFORDABILITY, SIMULATE_PAYMENT, GET_UPCOMING_EMIS, GET_LOAN_SUMMARY,
                GET_MAB_STATUS));
        TOOLS.put(AgentKind.PLANNER, List.of(GET_BALANCE, SEARCH_TRANSACTIONS, GET_SPENDING_HISTORY,
                GET_UPCOMING_EMIS, GET_LOAN_SUMMARY, GET_MAB_STATUS, SIMULATE_PAYMENT, LIST_PLANNED_EVENTS,
                GET_PLAN_VS_ACTUAL, ADD_PLANNED_EVENT, PROPOSE_MONTHLY_PLAN));
        TOOLS.put(AgentKind.DEALS, List.of(WEB_SEARCH_DEALS, CHECK_AFFORDABILITY, GET_BUDGET_STATUS));
    }

    private AgentScopes() {
    }

    /** The full scope set the agent is designed for. */
    public static Set<Scope> scopesOf(AgentKind agent) {
        return Set.copyOf(SCOPES.get(agent));
    }

    /** The agent's tool allow-list, in a stable order. */
    public static List<String> toolsOf(AgentKind agent) {
        return TOOLS.get(agent);
    }

    /** Agent scopes the caller's token also holds. Never more than the agent's own scopes. */
    public static Set<Scope> effectiveScopes(AgentKind agent, Set<Scope> callerScopes) {
        EnumSet<Scope> result = EnumSet.noneOf(Scope.class);
        result.addAll(SCOPES.get(agent));
        result.retainAll(callerScopes == null ? Set.of() : callerScopes);
        return result;
    }

    /** Tools on the agent's list that the given scopes allow (per {@link ToolScopes#required()}). */
    public static List<String> allowedTools(AgentKind agent, Set<Scope> scopes) {
        Set<String> allowed = new LinkedHashSet<>();
        for (String tool : TOOLS.get(agent)) {
            Set<Scope> required = ToolScopes.required().get(tool);
            if (required != null && !required.isEmpty() && scopes.containsAll(required)) {
                allowed.add(tool);
            }
        }
        return List.copyOf(allowed);
    }

    /**
     * Whether the caller can use the agent at all: at least one of its tools is allowed, and for the deals agent the
     * search tool itself (without {@code deals:search} it would only be a second insights agent).
     */
    public static boolean supports(AgentKind agent, Set<Scope> callerScopes) {
        List<String> allowed = allowedTools(agent, effectiveScopes(agent, callerScopes));
        return agent == AgentKind.DEALS ? allowed.contains(WEB_SEARCH_DEALS) : !allowed.isEmpty();
    }
}
