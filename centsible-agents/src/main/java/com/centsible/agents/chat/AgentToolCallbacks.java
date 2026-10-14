package com.centsible.agents.chat;

import com.centsible.tools.FinanceTools;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

import java.util.List;

/** Turns the {@code @Tool} methods of {@link FinanceTools} into Spring AI tool callbacks. */
public final class AgentToolCallbacks {

    private AgentToolCallbacks() {
    }

    public static List<ToolCallback> of(FinanceTools tools) {
        return List.of(MethodToolCallbackProvider.builder().toolObjects(tools).build().getToolCallbacks());
    }
}
