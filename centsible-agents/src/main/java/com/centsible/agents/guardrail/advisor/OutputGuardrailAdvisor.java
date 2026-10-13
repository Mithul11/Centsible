package com.centsible.agents.guardrail.advisor;

import com.centsible.agents.context.AgentContext;
import com.centsible.agents.guardrail.GuardrailViolationException;
import com.centsible.agents.guardrail.amount.AmountVerification;
import com.centsible.agents.guardrail.amount.AmountVerifier;
import com.centsible.agents.guardrail.audit.GuardrailAuditEvent;
import com.centsible.agents.guardrail.audit.GuardrailAuditEvent.Kind;
import com.centsible.agents.guardrail.audit.GuardrailAuditSink;
import com.centsible.agents.guardrail.pii.MaskResult;
import com.centsible.agents.guardrail.pii.PiiMasker;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Output guardrail. Outermost advisor, so it sees only the final reply (after the tool loop):
 * <ul>
 *   <li>re-scans the reply for PII and masks anything found with the request's placeholders;</li>
 *   <li>checks every money amount in the reply against the request's {@code ToolResultLedger}.
 *       On a mismatch the reply text is replaced by {@link #FAILED_VERIFICATION_REPLY} and the
 *       session is marked failed, so an unverified number is never passed through silently;</li>
 *   <li>writes the audit events for the request (masked types/counts, verification outcome),
 *       even when the call fails.</li>
 * </ul>
 */
public final class OutputGuardrailAdvisor implements CallAdvisor, StreamAdvisor {

    public static final String FAILED_VERIFICATION_REPLY =
            "I couldn't verify the numbers in my answer against your data, so I won't show it."
                    + " Please try asking again.";

    private final PiiMasker masker;
    private final AmountVerifier verifier;
    private final GuardrailAuditSink auditSink;

    public OutputGuardrailAdvisor(PiiMasker masker, AmountVerifier verifier, GuardrailAuditSink auditSink) {
        this.masker = masker;
        this.verifier = verifier;
        this.auditSink = auditSink;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        GuardrailSession session = GuardrailSession.require(request.context());
        try {
            ChatClientResponse response = chain.nextCall(request);
            return guard(response, session);
        } finally {
            auditMasking(session);
        }
    }

    private ChatClientResponse guard(ChatClientResponse response, GuardrailSession session) {
        ChatResponse chatResponse = response.chatResponse();
        if (chatResponse == null || chatResponse.getResults().isEmpty()) {
            return response;
        }
        int checked = 0;
        List<BigDecimal> unverified = new ArrayList<>();
        List<String> maskedTexts = new ArrayList<>();
        for (Generation generation : chatResponse.getResults()) {
            String text = generation.getOutput().getText();
            MaskResult masked = masker.mask(text == null ? "" : text, session.mapping());
            session.recordOutputMasking(masked.counts());
            AmountVerification v = verifier.verify(masked.text(), session.ledger());
            checked += v.checked();
            unverified.addAll(v.unverified());
            maskedTexts.add(masked.text());
        }
        AmountVerification verification = new AmountVerification(checked, unverified);
        session.recordVerification(verification);
        auditSink.record(GuardrailAuditEvent.amounts(session.agentContext(), unverified.size()));

        List<Generation> guarded = new ArrayList<>();
        for (int i = 0; i < chatResponse.getResults().size(); i++) {
            Generation original = chatResponse.getResults().get(i);
            String text = verification.passed() ? maskedTexts.get(i) : FAILED_VERIFICATION_REPLY;
            guarded.add(new Generation(new AssistantMessage(text), original.getMetadata()));
        }
        ChatResponse rebuilt = ChatResponse.builder().from(chatResponse).generations(guarded).build();
        return response.mutate().chatResponse(rebuilt).build();
    }

    private void auditMasking(GuardrailSession session) {
        AgentContext ctx = session.agentContext();
        if (!session.inputCounts().isEmpty()) {
            auditSink.record(GuardrailAuditEvent.masked(ctx, Kind.INPUT_MASKED, session.inputCounts()));
        }
        if (!session.outputCounts().isEmpty()) {
            auditSink.record(GuardrailAuditEvent.masked(ctx, Kind.OUTPUT_MASKED, session.outputCounts()));
        }
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return Flux.error(new GuardrailViolationException("Streaming is not supported through the guardrails"));
    }

    @Override
    public String getName() {
        return "centsible-output-guardrail";
    }

    @Override
    public int getOrder() {
        return GuardrailOrder.OUTPUT_GUARDRAIL;
    }
}
