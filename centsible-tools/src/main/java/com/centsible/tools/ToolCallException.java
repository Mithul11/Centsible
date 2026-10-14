package com.centsible.tools;

import com.centsible.core.audit.ToolAuditOutcome;

/**
 * A tool call that could not be completed. The message goes back to the model (Spring AI turns a tool's runtime
 * exception into the tool result), so it is short and never contains user data.
 */
public class ToolCallException extends RuntimeException {

    private final ToolAuditOutcome outcome;

    public ToolCallException(ToolAuditOutcome outcome, String message) {
        super(message);
        this.outcome = outcome;
    }

    public ToolAuditOutcome outcome() {
        return outcome;
    }
}
