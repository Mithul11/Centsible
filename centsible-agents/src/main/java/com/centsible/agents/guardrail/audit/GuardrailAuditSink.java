package com.centsible.agents.guardrail.audit;

/**
 * Receives guardrail audit events. Implementations must record only what the event carries
 * (types, counts, tool names, outcomes) and never try to recover masked values.
 */
@FunctionalInterface
public interface GuardrailAuditSink {

    void record(GuardrailAuditEvent event);
}
