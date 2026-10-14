package com.centsible.agents.guardrail;

import com.centsible.tools.context.AgentContext;
import com.centsible.tools.context.ToolScopeViolationException;
import com.centsible.agents.guardrail.advisor.GuardrailSession;
import com.centsible.agents.guardrail.amount.AmountVerification;
import com.centsible.tools.result.ToolResultLedger;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.core.OrderComparator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The only way agents talk to the model. Wraps a Spring AI {@link ChatClient} that was built with
 * the guardrail advisors as default advisors, and never exposes it, so callers cannot add a prompt
 * path that skips them. Only the blocking call path exists; the advisors refuse streaming.
 *
 * <p>Each call gets a fresh {@link GuardrailSession} (placeholder mapping, tool-result ledger)
 * which is wiped when the call returns.
 */
public final class GuardedChatClient {

    private final ChatClient chatClient;
    private final List<Advisor> advisors;

    GuardedChatClient(ChatClient chatClient, List<Advisor> advisors) {
        this.chatClient = chatClient;
        List<Advisor> sorted = new ArrayList<>(advisors);
        OrderComparator.sort(sorted);
        this.advisors = List.copyOf(sorted);
    }

    public GuardedReply call(AgentContext context, AgentPrompt prompt) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(prompt, "prompt");
        try (GuardrailSession session = new GuardrailSession(context)) {
            try {
                ChatResponse response = chatClient.prompt()
                        .messages(messages(prompt))
                        .options(options(prompt, context, session))
                        .advisors(spec -> spec.param(GuardrailSession.CONTEXT_KEY, session))
                        .call()
                        .chatResponse();
                return reply(response, session);
            } catch (RuntimeException e) {
                if (!causedByGuardrail(e)) {
                    throw e;
                }
                return new GuardedReply(GuardedReply.Status.BLOCKED, GuardedReply.BLOCKED_REPLY,
                        session.inputCounts(), session.outputCounts(), List.of());
            }
        }
    }

    private static boolean causedByGuardrail(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof GuardrailViolationException || t instanceof ToolScopeViolationException) {
                return true;
            }
        }
        return false;
    }

    /** The guardrail advisors installed on the underlying client, in execution order. */
    List<Advisor> advisors() {
        return advisors;
    }

    private static List<Message> messages(AgentPrompt prompt) {
        // Messages are passed as objects, not templates, so braces in user text are never rendered.
        List<Message> messages = new ArrayList<>(2);
        if (prompt.systemPrompt() != null && !prompt.systemPrompt().isBlank()) {
            messages.add(new SystemMessage(prompt.systemPrompt()));
        }
        messages.add(new UserMessage(prompt.userMessage()));
        return messages;
    }

    private static ToolCallingChatOptions options(AgentPrompt prompt, AgentContext context, GuardrailSession session) {
        return ToolCallingChatOptions.builder()
                .toolCallbacks(prompt.tools())
                .toolContext(Map.of(
                        AgentContext.TOOL_CONTEXT_KEY, context,
                        ToolResultLedger.TOOL_CONTEXT_KEY, session.ledger()))
                .build();
    }

    private static GuardedReply reply(ChatResponse response, GuardrailSession session) {
        AmountVerification verification = session.verification();
        String text = response == null || response.getResult() == null
                ? "" : Objects.requireNonNullElse(response.getResult().getOutput().getText(), "");
        GuardedReply.Status status = verification.passed()
                ? GuardedReply.Status.OK : GuardedReply.Status.FAILED_VERIFICATION;
        return new GuardedReply(status, text, session.inputCounts(), session.outputCounts(),
                verification.unverified());
    }
}
