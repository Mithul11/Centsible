package com.centsible.agents.guardrail;

import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.Objects;

/**
 * One agent turn: the agent's system prompt, the user's message (with any untrusted content
 * already wrapped by {@code UntrustedData.wrap}) and the tools offered for this agent only.
 */
public record AgentPrompt(String systemPrompt, String userMessage, List<ToolCallback> tools) {

    public AgentPrompt {
        Objects.requireNonNull(userMessage, "userMessage");
        tools = tools == null ? List.of() : List.copyOf(tools);
    }

    public static AgentPrompt of(String systemPrompt, String userMessage) {
        return new AgentPrompt(systemPrompt, userMessage, List.of());
    }
}
