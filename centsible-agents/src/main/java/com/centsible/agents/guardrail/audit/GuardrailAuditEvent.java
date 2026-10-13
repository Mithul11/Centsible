package com.centsible.agents.guardrail.audit;

import com.centsible.agents.context.AgentContext;
import com.centsible.agents.guardrail.pii.PiiType;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One guardrail decision for the audit log. Holds types and counts only, never masked values,
 * reply text or amounts.
 *
 * @param counts            PII type → number of findings masked or removed (masking events only)
 * @param toolName          the tool involved (tool-call events only), otherwise null
 * @param unverifiedAmounts how many reply amounts had no tool source (verification events only)
 */
public record GuardrailAuditEvent(
        UUID userId, String agent, Kind kind, Map<PiiType, Integer> counts, String toolName, int unverifiedAmounts) {

    public enum Kind {
        INPUT_MASKED,
        OUTPUT_MASKED,
        AMOUNTS_VERIFIED,
        AMOUNTS_FAILED_VERIFICATION,
        TOOL_CALL_BLOCKED
    }

    public GuardrailAuditEvent {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(agent, "agent");
        Objects.requireNonNull(kind, "kind");
        counts = counts == null ? Map.of() : Map.copyOf(counts);
    }

    public static GuardrailAuditEvent masked(AgentContext ctx, Kind kind, Map<PiiType, Integer> counts) {
        return new GuardrailAuditEvent(ctx.userId(), ctx.agentName(), kind, counts, null, 0);
    }

    public static GuardrailAuditEvent amounts(AgentContext ctx, int unverified) {
        Kind kind = unverified == 0 ? Kind.AMOUNTS_VERIFIED : Kind.AMOUNTS_FAILED_VERIFICATION;
        return new GuardrailAuditEvent(ctx.userId(), ctx.agentName(), kind, Map.of(), null, unverified);
    }

    public static GuardrailAuditEvent toolCallBlocked(AgentContext ctx, String toolName) {
        return new GuardrailAuditEvent(ctx.userId(), ctx.agentName(), Kind.TOOL_CALL_BLOCKED, Map.of(), toolName, 0);
    }
}
