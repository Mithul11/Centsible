package com.centsible.agents.context;

import com.centsible.core.auth.Scope;

import java.util.Map;
import java.util.Set;

/**
 * Allows a tool only when it is registered with a non-empty set of required scopes and the
 * agent's context holds all of them. Unknown tools and tools registered without scopes are denied.
 */
public final class ScopeBasedToolCallAuthorizer implements ToolCallAuthorizer {

    private final Map<String, Set<Scope>> requiredScopesByTool;

    /** @param requiredScopesByTool tool name → scopes the agent must hold to call it */
    public ScopeBasedToolCallAuthorizer(Map<String, Set<Scope>> requiredScopesByTool) {
        this.requiredScopesByTool = Map.copyOf(requiredScopesByTool);
    }

    @Override
    public void authorize(AgentContext context, String toolName) {
        Set<Scope> required = toolName == null ? null : requiredScopesByTool.get(toolName);
        if (required == null || required.isEmpty()) {
            throw new ToolScopeViolationException(String.valueOf(toolName), "unknown tool");
        }
        if (!context.hasAll(required)) {
            throw new ToolScopeViolationException(toolName,
                    "requires " + Scope.format(required) + " for agent " + context.agentName());
        }
    }
}
