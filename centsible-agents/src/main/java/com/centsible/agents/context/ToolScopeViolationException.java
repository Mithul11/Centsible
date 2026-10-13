package com.centsible.agents.context;

import com.centsible.agents.guardrail.GuardrailViolationException;

/** A tool was offered to or requested by the model outside the agent's scopes. */
public class ToolScopeViolationException extends GuardrailViolationException {

    private final String toolName;

    public ToolScopeViolationException(String toolName, String reason) {
        super("Tool '" + toolName + "' not allowed: " + reason);
        this.toolName = toolName;
    }

    public String toolName() {
        return toolName;
    }
}
