package com.centsible.agents;

import com.centsible.core.auth.Scope;
import com.centsible.tools.ToolNames;
import com.centsible.tools.ToolScopes;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Agent → scopes → tools mapping. */
class AgentScopesTest {

    private static final Set<String> WRITE_TOOLS = Set.of(ToolNames.ADD_PLANNED_EVENT, ToolNames.PROPOSE_CATEGORIES,
            ToolNames.PROPOSE_MONTHLY_PLAN);

    @Test
    void scopesMatchTheBrief() {
        assertThat(AgentScopes.scopesOf(AgentKind.CATEGORIZER)).containsExactlyInAnyOrder(Scope.TXN_READ, Scope.TXN_WRITE);
        assertThat(AgentScopes.scopesOf(AgentKind.INSIGHTS))
                .containsExactlyInAnyOrder(Scope.TXN_READ, Scope.BUDGET_READ, Scope.LOAN_READ);
        assertThat(AgentScopes.scopesOf(AgentKind.PLANNER))
                .containsExactlyInAnyOrder(Scope.TXN_READ, Scope.LOAN_READ, Scope.PLAN_WRITE);
    }

    @Test
    void everyListedToolIsKnownAndAllowedByTheAgentsOwnScopes() {
        for (AgentKind agent : AgentKind.values()) {
            List<String> tools = AgentScopes.toolsOf(agent);
            assertThat(ToolScopes.required().keySet()).containsAll(tools);
            assertThat(AgentScopes.allowedTools(agent, AgentScopes.scopesOf(agent))).as(agent.name())
                    .containsExactlyElementsOf(tools);
        }
    }

    @Test
    void insightsIsReadOnlyAndCategorizerHasOnlyItsTwoTools() {
        assertThat(AgentScopes.toolsOf(AgentKind.INSIGHTS)).doesNotContainAnyElementsOf(WRITE_TOOLS);
        assertThat(AgentScopes.toolsOf(AgentKind.CATEGORIZER))
                .containsExactly(ToolNames.SEARCH_TRANSACTIONS, ToolNames.PROPOSE_CATEGORIES);
        assertThat(AgentScopes.toolsOf(AgentKind.PLANNER)).doesNotContain(ToolNames.PROPOSE_CATEGORIES,
                ToolNames.GET_BUDGET_STATUS, ToolNames.CHECK_AFFORDABILITY);
    }

    @Test
    void effectiveScopesAreTheIntersectionWithTheCallersToken() {
        Set<Scope> token = EnumSet.of(Scope.TXN_READ, Scope.BUDGET_WRITE, Scope.DEALS_SEARCH, Scope.PLAN_WRITE);

        assertThat(AgentScopes.effectiveScopes(AgentKind.INSIGHTS, token)).containsExactly(Scope.TXN_READ);
        assertThat(AgentScopes.effectiveScopes(AgentKind.PLANNER, token))
                .containsExactlyInAnyOrder(Scope.TXN_READ, Scope.PLAN_WRITE);
        assertThat(AgentScopes.allowedTools(AgentKind.CATEGORIZER, AgentScopes.effectiveScopes(AgentKind.CATEGORIZER,
                token))).containsExactly(ToolNames.SEARCH_TRANSACTIONS);
    }

    @Test
    void anAgentIsSupportedOnlyWhenAtLeastOneOfItsToolsIsAllowed() {
        assertThat(AgentScopes.supports(AgentKind.INSIGHTS, EnumSet.of(Scope.LOAN_READ))).isTrue();
        assertThat(AgentScopes.supports(AgentKind.INSIGHTS, EnumSet.of(Scope.PLAN_WRITE))).isFalse();
        assertThat(AgentScopes.supports(AgentKind.CATEGORIZER, EnumSet.of(Scope.TXN_WRITE))).isFalse();
        assertThat(AgentScopes.supports(AgentKind.PLANNER, Set.of())).isFalse();
    }
}
