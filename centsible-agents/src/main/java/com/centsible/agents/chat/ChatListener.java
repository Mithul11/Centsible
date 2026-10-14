package com.centsible.agents.chat;

import com.centsible.agents.AgentKind;

/**
 * Progress callbacks while a chat request runs, used to stream progress events to the client before the
 * verified reply is ready. Carries only the agent and tool names, never data.
 */
public interface ChatListener {

    ChatListener NONE = new ChatListener() {
    };

    default void onRoute(AgentKind agent, boolean classifiedByModel) {
    }

    default void onToolCall(String toolName) {
    }
}
