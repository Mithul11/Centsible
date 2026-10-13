package com.centsible.agents.guardrail.advisor;

import com.centsible.agents.guardrail.GuardrailViolationException;
import com.centsible.agents.guardrail.pii.MaskResult;
import com.centsible.agents.guardrail.pii.PiiMasker;
import com.centsible.agents.guardrail.pii.PiiType;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Input guardrail. Runs right before every model call (inside the tool loop) and:
 * <ul>
 *   <li>masks PII in system, user, assistant and tool-result messages with the request's
 *       placeholders, and removes OTPs, passwords and CVVs;</li>
 *   <li>records the numbers in tool results and the user's own amounts in the request's
 *       {@code ToolResultLedger} for the output amount check;</li>
 *   <li>rejects media attachments (they cannot be scanned yet) and unknown message types.</li>
 * </ul>
 * Streaming is refused: only the call path is guarded end to end.
 */
public final class InputGuardrailAdvisor implements CallAdvisor, StreamAdvisor {

    private final PiiMasker masker;

    public InputGuardrailAdvisor(PiiMasker masker) {
        this.masker = masker;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        GuardrailSession session = GuardrailSession.require(request.context());
        Map<PiiType, Integer> counts = new EnumMap<>(PiiType.class);
        Prompt masked = maskPrompt(request.prompt(), session, counts);
        session.recordInputMasking(counts);
        return chain.nextCall(request.mutate().prompt(masked).build());
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return Flux.error(new GuardrailViolationException("Streaming is not supported through the guardrails"));
    }

    private Prompt maskPrompt(Prompt prompt, GuardrailSession session, Map<PiiType, Integer> counts) {
        List<Message> out = new ArrayList<>(prompt.getInstructions().size());
        for (Message message : prompt.getInstructions()) {
            out.add(maskMessage(message, session, counts));
        }
        return new Prompt(out, prompt.getOptions());
    }

    private Message maskMessage(Message message, GuardrailSession session, Map<PiiType, Integer> counts) {
        if (message instanceof UserMessage user) {
            if (!user.getMedia().isEmpty()) {
                throw new GuardrailViolationException("Media attachments cannot be scanned for PII yet");
            }
            session.ledger().recordUserInput(user.getText());
            return UserMessage.builder().text(mask(user.getText(), session, counts)).metadata(user.getMetadata()).build();
        }
        if (message instanceof SystemMessage system) {
            return SystemMessage.builder().text(mask(system.getText(), session, counts))
                    .metadata(system.getMetadata()).build();
        }
        if (message instanceof ToolResponseMessage tool) {
            List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>();
            for (ToolResponseMessage.ToolResponse r : tool.getResponses()) {
                session.ledger().recordToolResult(r.id(), r.name(), r.responseData());
                responses.add(new ToolResponseMessage.ToolResponse(r.id(), r.name(),
                        mask(r.responseData(), session, counts)));
            }
            return ToolResponseMessage.builder().responses(responses).metadata(tool.getMetadata()).build();
        }
        if (message instanceof AssistantMessage assistant) {
            return AssistantMessage.builder()
                    .content(assistant.getText() == null ? null : mask(assistant.getText(), session, counts))
                    .properties(assistant.getMetadata())
                    .toolCalls(assistant.getToolCalls())
                    .media(assistant.getMedia())
                    .build();
        }
        throw new GuardrailViolationException("Unsupported message type: " + message.getMessageType());
    }

    private String mask(String text, GuardrailSession session, Map<PiiType, Integer> counts) {
        MaskResult result = masker.mask(text, session.mapping());
        result.counts().forEach((type, n) -> counts.merge(type, n, Integer::sum));
        return result.text();
    }

    @Override
    public String getName() {
        return "centsible-input-guardrail";
    }

    @Override
    public int getOrder() {
        return GuardrailOrder.INPUT_GUARDRAIL;
    }
}
