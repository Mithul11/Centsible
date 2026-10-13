package com.centsible.agents.guardrail.audit;

import com.centsible.agents.guardrail.pii.PiiType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.TreeMap;

/** Writes guardrail events to the {@code centsible.audit.guardrail} logger: types and counts only. */
public final class LoggingGuardrailAuditSink implements GuardrailAuditSink {

    private static final Logger AUDIT = LoggerFactory.getLogger("centsible.audit.guardrail");

    @Override
    public void record(GuardrailAuditEvent event) {
        if (AUDIT.isInfoEnabled()) {
            AUDIT.info(format(event));
        }
    }

    static String format(GuardrailAuditEvent event) {
        StringBuilder sb = new StringBuilder("guardrail kind=").append(event.kind())
                .append(" agent=").append(event.agent())
                .append(" user=").append(event.userId());
        if (!event.counts().isEmpty()) {
            Map<PiiType, Integer> sorted = new TreeMap<>(event.counts());
            sb.append(" masked=").append(sorted);
        }
        if (event.toolName() != null) {
            sb.append(" tool=").append(event.toolName());
        }
        if (event.unverifiedAmounts() > 0) {
            sb.append(" unverifiedAmounts=").append(event.unverifiedAmounts());
        }
        return sb.toString();
    }
}
