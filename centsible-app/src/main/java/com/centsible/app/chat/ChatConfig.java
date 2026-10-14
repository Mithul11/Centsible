package com.centsible.app.chat;

import com.centsible.agents.chat.AgentToolCallbacks;
import com.centsible.agents.chat.Supervisor;
import com.centsible.agents.guardrail.GuardedChatClientFactory;
import com.centsible.agents.guardrail.audit.LoggingGuardrailAuditSink;
import com.centsible.agents.guardrail.pii.PiiMasker;
import com.centsible.tools.DealsTools;
import com.centsible.tools.FinanceTools;
import com.centsible.tools.ToolScopes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.tool.ToolCallingManager;

/**
 * Wires the chat agents. The model comes from the Spring AI provider starter selected by
 * {@code spring.ai.model.chat=${CENTSIBLE_LLM_PROVIDER:none}}; it is only ever wrapped by
 * {@link GuardedChatClientFactory}, which installs every guardrail with {@link ToolScopes#authorizer()}.
 * The auto-configured {@code ChatClient.Builder} is disabled ({@code spring.ai.chat.client.enabled=false}).
 */
@Configuration
public class ChatConfig {

    private static final Logger log = LoggerFactory.getLogger(ChatConfig.class);

    @Bean
    public ChatGateway chatGateway(ObjectProvider<ChatModel> chatModels, FinanceTools financeTools,
                                   DealsTools dealsTools) {
        ChatModel model = chatModels.getIfUnique();
        if (model == null) {
            log.info("No LLM provider configured (CENTSIBLE_LLM_PROVIDER=none); /api/chat answers 503.");
            return ChatGateway.unavailable();
        }
        GuardedChatClientFactory factory = new GuardedChatClientFactory(PiiMasker.withDefaultDetectors(),
                ToolScopes.authorizer(), new LoggingGuardrailAuditSink(), ToolCallingManager.builder().build());
        return ChatGateway.of(new Supervisor(factory.create(model), AgentToolCallbacks.of(financeTools, dealsTools),
                dealsTools.searchEnabled()));
    }
}
