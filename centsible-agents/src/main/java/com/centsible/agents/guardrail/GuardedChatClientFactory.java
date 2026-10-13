package com.centsible.agents.guardrail;

import com.centsible.agents.context.ToolCallAuthorizer;
import com.centsible.agents.guardrail.advisor.GuardrailOrder;
import com.centsible.agents.guardrail.advisor.InputGuardrailAdvisor;
import com.centsible.agents.guardrail.advisor.OutputGuardrailAdvisor;
import com.centsible.agents.guardrail.advisor.ToolScopeGuardrailAdvisor;
import com.centsible.agents.guardrail.amount.AmountVerifier;
import com.centsible.agents.guardrail.audit.GuardrailAuditSink;
import com.centsible.agents.guardrail.pii.PiiMasker;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.tool.ToolCallingManager;

import java.util.List;
import java.util.Objects;

/**
 * The single place in the code base that builds a Spring AI {@link ChatClient}. Every client it
 * builds has, as default advisors, in this order:
 * output guardrail → tool-call loop → tool-scope guardrail → input guardrail → model.
 * There is no option to leave any of them out. A source-scan test fails the build if anything else
 * builds a {@code ChatClient} or calls a {@code ChatModel} directly.
 */
public final class GuardedChatClientFactory {

    private final PiiMasker masker;
    private final ToolCallAuthorizer authorizer;
    private final GuardrailAuditSink auditSink;
    private final ToolCallingManager toolCallingManager;

    public GuardedChatClientFactory(PiiMasker masker, ToolCallAuthorizer authorizer,
                                    GuardrailAuditSink auditSink, ToolCallingManager toolCallingManager) {
        this.masker = Objects.requireNonNull(masker, "masker");
        this.authorizer = Objects.requireNonNull(authorizer, "authorizer");
        this.auditSink = Objects.requireNonNull(auditSink, "auditSink");
        this.toolCallingManager = Objects.requireNonNull(toolCallingManager, "toolCallingManager");
    }

    public GuardedChatClient create(ChatModel chatModel) {
        Objects.requireNonNull(chatModel, "chatModel");
        List<Advisor> advisors = guardrailAdvisors();
        ChatClient client = ChatClient.builder(chatModel).defaultAdvisors(advisors).build();
        return new GuardedChatClient(client, advisors);
    }

    private List<Advisor> guardrailAdvisors() {
        return List.of(
                new OutputGuardrailAdvisor(masker, new AmountVerifier(), auditSink),
                ToolCallAdvisor.builder()
                        .toolCallingManager(toolCallingManager)
                        .advisorOrder(GuardrailOrder.TOOL_CALL_LOOP)
                        .build(),
                new ToolScopeGuardrailAdvisor(authorizer, auditSink),
                new InputGuardrailAdvisor(masker));
    }
}
