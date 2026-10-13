package com.centsible.agents.context;

import com.centsible.core.auth.Scope;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScopeBasedToolCallAuthorizerTest {

    private final ScopeBasedToolCallAuthorizer authorizer = new ScopeBasedToolCallAuthorizer(Map.of(
            "listTransactions", Set.of(Scope.TXN_READ),
            "proposePlan", Set.of(Scope.PLAN_WRITE, Scope.LOAN_READ),
            "unscoped", Set.of()));

    private final AgentContext insights = new AgentContext(UUID.randomUUID(), "insights", Set.of(Scope.TXN_READ));

    @Test
    void allowsToolsWhoseScopesAreHeld() {
        assertThatCode(() -> authorizer.authorize(insights, "listTransactions")).doesNotThrowAnyException();
    }

    @Test
    void deniesMissingScopesUnknownToolsAndToolsWithoutScopes() {
        assertThatThrownBy(() -> authorizer.authorize(insights, "proposePlan"))
                .isInstanceOf(ToolScopeViolationException.class)
                .hasMessage("Tool 'proposePlan' not allowed: requires plan:write loan:read for agent insights");
        assertThatThrownBy(() -> authorizer.authorize(insights, "deleteEverything"))
                .isInstanceOf(ToolScopeViolationException.class).hasMessageContaining("unknown tool");
        assertThatThrownBy(() -> authorizer.authorize(insights, "unscoped"))
                .isInstanceOf(ToolScopeViolationException.class);
        assertThatThrownBy(() -> authorizer.authorize(insights, null))
                .isInstanceOf(ToolScopeViolationException.class);
    }

    @Test
    void agentContextIsImmutableAndValidated() {
        AgentContext empty = new AgentContext(UUID.randomUUID(), "deals", null);
        assertThatThrownBy(() -> empty.scopes().add(Scope.TXN_WRITE)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new AgentContext(null, "x", Set.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AgentContext(UUID.randomUUID(), " ", Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
