package com.centsible.tools.context;

/**
 * A tool was offered to, requested by or called for an agent outside its scopes. Thrown by the
 * {@link ToolCallAuthorizer} (used both by the guardrail advisors in {@code centsible-agents} and by
 * {@code FinanceTools} itself), so the request fails closed.
 */
public class ToolScopeViolationException extends RuntimeException {

    private final String toolName;

    public ToolScopeViolationException(String toolName, String reason) {
        super("Tool '" + toolName + "' not allowed: " + reason);
        this.toolName = toolName;
    }

    public String toolName() {
        return toolName;
    }
}
