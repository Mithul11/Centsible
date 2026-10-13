package com.centsible.agents.guardrail.advisor;

import com.centsible.agents.context.AgentContext;
import com.centsible.agents.guardrail.GuardrailViolationException;
import com.centsible.agents.guardrail.amount.AmountVerification;
import com.centsible.agents.guardrail.amount.ToolResultLedger;
import com.centsible.agents.guardrail.pii.PiiMapping;
import com.centsible.agents.guardrail.pii.PiiType;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Per-request guardrail state shared by the advisors through the advisor context: the agent
 * context, the placeholder mapping, the tool-result ledger and what the guardrails decided.
 *
 * <p>Created by {@code GuardedChatClient} for one call and closed (wiped) when the call ends. Never
 * stored, serialised or logged.
 */
public final class GuardrailSession implements AutoCloseable {

    /** Advisor-context key. Every guardrail advisor fails closed when it is missing. */
    public static final String CONTEXT_KEY = "centsible.guardrail.session";

    private final AgentContext agentContext;
    private final PiiMapping mapping = new PiiMapping();
    private final ToolResultLedger ledger = new ToolResultLedger();
    private final Map<PiiType, Integer> inputCounts = new EnumMap<>(PiiType.class);
    private final Map<PiiType, Integer> outputCounts = new EnumMap<>(PiiType.class);
    private AmountVerification verification = new AmountVerification(0, List.of());
    private int modelCalls;

    public GuardrailSession(AgentContext agentContext) {
        this.agentContext = Objects.requireNonNull(agentContext, "agentContext");
    }

    /** The session for this request, or a {@link GuardrailViolationException} if none was set. */
    public static GuardrailSession require(Map<String, Object> advisorContext) {
        Object value = advisorContext == null ? null : advisorContext.get(CONTEXT_KEY);
        if (value instanceof GuardrailSession session) {
            return session;
        }
        throw new GuardrailViolationException("No guardrail session on the request; refusing to call the model");
    }

    public AgentContext agentContext() {
        return agentContext;
    }

    public PiiMapping mapping() {
        return mapping;
    }

    public ToolResultLedger ledger() {
        return ledger;
    }

    /**
     * Records what one model call's prompt had masked. The tool loop resends the whole history on
     * every iteration, so per type the maximum across iterations is kept rather than the sum.
     */
    public synchronized void recordInputMasking(Map<PiiType, Integer> counts) {
        modelCalls++;
        counts.forEach((type, n) -> inputCounts.merge(type, n, Math::max));
    }

    public synchronized void recordOutputMasking(Map<PiiType, Integer> counts) {
        counts.forEach((type, n) -> outputCounts.merge(type, n, Integer::sum));
    }

    public synchronized void recordVerification(AmountVerification result) {
        this.verification = result;
    }

    public synchronized Map<PiiType, Integer> inputCounts() {
        return Map.copyOf(inputCounts);
    }

    public synchronized Map<PiiType, Integer> outputCounts() {
        return Map.copyOf(outputCounts);
    }

    public synchronized AmountVerification verification() {
        return verification;
    }

    /** Number of model calls that passed through the input guardrail. */
    public synchronized int modelCalls() {
        return modelCalls;
    }

    @Override
    public void close() {
        mapping.clear();
        ledger.clear();
    }

    @Override
    public String toString() {
        return "GuardrailSession[agent=" + agentContext.agentName() + "]";
    }
}
