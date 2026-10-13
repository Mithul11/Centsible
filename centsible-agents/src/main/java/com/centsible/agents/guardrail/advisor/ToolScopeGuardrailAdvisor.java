package com.centsible.agents.guardrail.advisor;

import com.centsible.agents.context.AgentContext;
import com.centsible.agents.context.ToolCallAuthorizer;
import com.centsible.agents.context.ToolScopeViolationException;
import com.centsible.agents.guardrail.GuardrailViolationException;
import com.centsible.agents.guardrail.audit.GuardrailAuditEvent;
import com.centsible.agents.guardrail.audit.GuardrailAuditSink;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import reactor.core.publisher.Flux;

import java.util.HashSet;
import java.util.Set;

/**
 * Tool-call guardrail. Sits inside the tool loop, so it runs for every model call:
 * <ul>
 *   <li>before the call, every tool offered to the model must be allowed for the agent's scopes;</li>
 *   <li>after the call, every tool call the model asks for must be one of the offered tools and
 *       allowed for the agent's scopes. A violation is audited and aborts the request before the
 *       tool loop executes anything.</li>
 * </ul>
 */
public final class ToolScopeGuardrailAdvisor implements CallAdvisor, StreamAdvisor {

    private final ToolCallAuthorizer authorizer;
    private final GuardrailAuditSink auditSink;

    public ToolScopeGuardrailAdvisor(ToolCallAuthorizer authorizer, GuardrailAuditSink auditSink) {
        this.authorizer = authorizer;
        this.auditSink = auditSink;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        GuardrailSession session = GuardrailSession.require(request.context());
        AgentContext ctx = session.agentContext();
        Set<String> offered = offeredTools(request);
        offered.forEach(name -> authorize(ctx, name));

        ChatClientResponse response = chain.nextCall(request);

        if (response.chatResponse() != null) {
            for (Generation generation : response.chatResponse().getResults()) {
                for (AssistantMessage.ToolCall call : generation.getOutput().getToolCalls()) {
                    if (!offered.contains(call.name())) {
                        block(ctx, new ToolScopeViolationException(call.name(), "not offered to this agent"));
                    }
                    authorize(ctx, call.name());
                }
            }
        }
        return response;
    }

    private static Set<String> offeredTools(ChatClientRequest request) {
        Set<String> names = new HashSet<>();
        if (request.prompt().getOptions() instanceof ToolCallingChatOptions options) {
            for (ToolCallback callback : options.getToolCallbacks()) {
                names.add(callback.getToolDefinition().name());
            }
            names.addAll(options.getToolNames());
        }
        return names;
    }

    private void authorize(AgentContext ctx, String toolName) {
        try {
            authorizer.authorize(ctx, toolName);
        } catch (ToolScopeViolationException e) {
            block(ctx, e);
        }
    }

    private void block(AgentContext ctx, ToolScopeViolationException e) {
        auditSink.record(GuardrailAuditEvent.toolCallBlocked(ctx, e.toolName()));
        throw e;
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return Flux.error(new GuardrailViolationException("Streaming is not supported through the guardrails"));
    }

    @Override
    public String getName() {
        return "centsible-tool-scope-guardrail";
    }

    @Override
    public int getOrder() {
        return GuardrailOrder.TOOL_SCOPE_GUARDRAIL;
    }
}
