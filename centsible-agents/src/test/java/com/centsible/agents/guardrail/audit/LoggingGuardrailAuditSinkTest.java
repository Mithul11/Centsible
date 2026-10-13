package com.centsible.agents.guardrail.audit;

import com.centsible.agents.context.AgentContext;
import com.centsible.agents.guardrail.audit.GuardrailAuditEvent.Kind;
import com.centsible.agents.guardrail.pii.PiiType;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class LoggingGuardrailAuditSinkTest {

    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final AgentContext ctx = new AgentContext(USER, "insights", Set.of());

    @Test
    void formatsTypesAndCountsOnly() {
        String line = LoggingGuardrailAuditSink.format(GuardrailAuditEvent.masked(ctx, Kind.INPUT_MASKED,
                Map.of(PiiType.PAN, 1, PiiType.CARD, 2, PiiType.OTP, 1)));

        assertThat(line).isEqualTo("guardrail kind=INPUT_MASKED agent=insights user=" + USER
                + " masked={OTP=1, CARD=2, PAN=1}");
    }

    @Test
    void formatsVerificationAndBlockedToolEvents() {
        assertThat(LoggingGuardrailAuditSink.format(GuardrailAuditEvent.amounts(ctx, 2)))
                .isEqualTo("guardrail kind=AMOUNTS_FAILED_VERIFICATION agent=insights user=" + USER + " unverifiedAmounts=2");
        assertThat(LoggingGuardrailAuditSink.format(GuardrailAuditEvent.toolCallBlocked(ctx, "proposePlan")))
                .isEqualTo("guardrail kind=TOOL_CALL_BLOCKED agent=insights user=" + USER + " tool=proposePlan");
    }

    @Test
    void recordDoesNotThrow() {
        assertThatCode(() -> new LoggingGuardrailAuditSink().record(GuardrailAuditEvent.amounts(ctx, 0)))
                .doesNotThrowAnyException();
    }
}
