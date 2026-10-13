package com.centsible.agents.context;

/**
 * Decides whether an agent may call a tool. Used by the guardrails both for the tools offered to the
 * model and for every tool call the model asks for. Implementations must fail closed: unknown
 * tools are denied.
 */
public interface ToolCallAuthorizer {

    /** @throws ToolScopeViolationException when the call is not allowed for this context */
    void authorize(AgentContext context, String toolName);
}
