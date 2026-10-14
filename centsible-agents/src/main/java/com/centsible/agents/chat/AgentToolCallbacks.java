package com.centsible.agents.chat;

import com.centsible.tools.DealsTools;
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

    /** Finance tools plus {@code web_search_deals}; the deals tool is left out when no search provider is set. */
    public static List<ToolCallback> of(FinanceTools tools, DealsTools deals) {
        Object[] objects = deals != null && deals.searchEnabled() ? new Object[] {tools, deals} : new Object[] {tools};
        return List.of(MethodToolCallbackProvider.builder().toolObjects(objects).build().getToolCallbacks());
    }
}
