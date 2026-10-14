package com.centsible.agents;

import com.centsible.agents.routing.IntentRouter;
import com.centsible.core.auth.Scope;
import com.centsible.tools.ToolScopes;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;

class DealsAgentScopesTest {

    @Test
    void dealsAgentHasSearchAndBudgetReadsOnlyAndNoWriteTool() {
        assertThat(AgentScopes.scopesOf(AgentKind.DEALS)).containsExactlyInAnyOrder(Scope.DEALS_SEARCH, Scope.BUDGET_READ);
        assertThat(AgentScopes.toolsOf(AgentKind.DEALS))
                .containsExactly("web_search_deals", "check_affordability", "get_budget_status");
        assertThat(AgentScopes.toolsOf(AgentKind.DEALS)).allSatisfy(tool -> assertThat(ToolScopes.required().get(tool))
                .doesNotContain(Scope.TXN_WRITE, Scope.PLAN_WRITE, Scope.BUDGET_WRITE, Scope.IMPORT_RUN));
        assertThat(AgentScopes.allowedTools(AgentKind.DEALS, EnumSet.allOf(Scope.class)))
                .containsExactly("web_search_deals", "check_affordability", "get_budget_status");
    }

    @Test
    void dealsAgentNeedsDealsSearch() {
        assertThat(AgentScopes.supports(AgentKind.DEALS, EnumSet.of(Scope.DEALS_SEARCH))).isTrue();
        assertThat(AgentScopes.supports(AgentKind.DEALS, EnumSet.of(Scope.BUDGET_READ))).isFalse();
        assertThat(AgentScopes.effectiveScopes(AgentKind.DEALS, EnumSet.allOf(Scope.class)))
                .containsExactlyInAnyOrder(Scope.DEALS_SEARCH, Scope.BUDGET_READ);
    }

    @Test
    void dealsIntentsRouteToTheDealsAgent() {
        IntentRouter router = new IntentRouter();
        for (String q : new String[] {"Find me the best price for a 55 inch TV", "Any offers on a washing machine?",
                "Where can I buy an air fryer?", "What's the cheapest Pixel 9 and can I afford it?"}) {
            assertThat(IntentRouter.agentFor(router.route(q))).as(q).isEqualTo(AgentKind.DEALS);
        }
        assertThat(AgentPrompts.systemPrompt(AgentKind.DEALS)).contains("web_search_deals", "3 to 5", "checkedAt",
                "check_affordability").containsIgnoringCase("never say or imply").containsIgnoringCase("never recommend");
    }
}
