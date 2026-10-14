package com.centsible.core.audit;

/** How one tool call ended. */
public enum ToolAuditOutcome {
    /** The tool ran and returned a result. */
    OK,
    /** The agent lacked a required scope (or the tool is unknown); nothing was read or written. */
    DENIED,
    /** An addressed resource does not exist or belongs to another user. */
    NOT_FOUND,
    /** The arguments were missing, malformed or out of bounds. */
    INVALID,
    /** Any other failure. */
    ERROR
}
